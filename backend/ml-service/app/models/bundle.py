"""
Trusted OliveSmart V5 model artifact loader, integrity verifier, and manifest builder.
Loads ONLY trusted project-owned artifacts; never retrains or recalibrates models.
"""

import csv
import hashlib
import json
import logging
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import joblib
import numpy as np
import pandas as pd
import torch
import xgboost as xgb

from app.models.architectures import DenseAE, LSTMAE
from app.schemas.contracts import ModelManifestDto

logger = logging.getLogger(__name__)

# Canonical IDs matching Analysis Service and Phase 5/6 contracts.
# NOTE: 'persistence' is strictly a predictor and NEVER registered as a detector.
DETECTOR_IDS: list[str] = [
    "seasonal_zscore",
    "isolation_forest",
    "one_class_svm",
    "dense_autoencoder",
    "lstm_autoencoder",
    "xgboost_no_weather",
    "xgboost_with_weather",
]

PREDICTOR_IDS: list[str] = [
    "seasonal_median",
    "persistence",
    "xgboost_no_weather",
    "xgboost_with_weather",
]

NOTEBOOK_TO_DETECTOR_ID: dict[str, str] = {
    "Z-score": "seasonal_zscore",
    "Isolation Forest": "isolation_forest",
    "One-Class SVM": "one_class_svm",
    "Autoencoder": "dense_autoencoder",
    "LSTM-AE": "lstm_autoencoder",
    "XGBoost sans météo": "xgboost_no_weather",
    "XGBoost + météo": "xgboost_with_weather",
}

REQUIRED_RUNTIME_ARTIFACTS: list[str] = [
    "Isolation_Forest.joblib",
    "One-Class_SVM.joblib",
    "Autoencoder.pt",
    "LSTM-AE.pt",
    "XGBoost_sans_météo.json",
    "XGBoost_+_météo.json",
    "seasonal_reference.npz",
    "thresholds.csv",
    "configuration.json",
    "pixels.csv",
]

XGB_BOOSTING_ROUNDS = 62  # best_iteration = 61 -> first 62 trees (iteration_range=(0, 62))


class ArtifactIntegrityError(RuntimeError):
    """Raised when required V5 artifacts are missing, corrupted, or incompatible."""


@dataclass
class V5ModelBundle:
    model_version: str
    manifest_checksum: str
    manifest_dto: ModelManifestDto
    supported_area_id: str
    configuration: dict[str, Any]
    artifact_hashes: dict[str, str]
    device: str

    # Reference arrays aligned by source_pixel_ids (shape: [11173, 52, 4])
    source_pixel_ids: np.ndarray  # dtype str, shape (P,)
    pixel_index: dict[str, int]
    reference: np.ndarray  # float32 (P, 52, 4)
    scale: np.ndarray  # float32 (P, 52, 4)

    # Pixel reference metadata aligned to source_pixel_ids order
    pixel_longitudes: np.ndarray  # float64 (P,)
    pixel_latitudes: np.ndarray  # float64 (P,)
    pixel_altitudes: np.ndarray  # float32 (P,)
    pixel_splits: np.ndarray  # str (P,) -> 'fit' | 'heldout' | 'buffer'

    # Trained models (inference-only)
    isolation_forest: Any
    one_class_svm: Any
    dense_autoencoder: DenseAE
    lstm_autoencoder: LSTMAE
    xgb_no_weather: xgb.Booster
    xgb_with_weather: xgb.Booster

    # Full-precision thresholds keyed by canonical detector ID
    thresholds: dict[str, float]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest().lower()


def resolve_device(requested_device: str) -> str:
    req = (requested_device or "cpu").strip().lower()
    if req == "cuda" and torch.cuda.is_available():
        return "cuda"
    return "cpu"


def _load_expected_hashes(manifest_path: Path) -> dict[str, str]:
    if not manifest_path.is_file():
        raise ArtifactIntegrityError(f"Artifact hash manifest not found: {manifest_path}")
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    members = data.get("members")
    if not isinstance(members, dict):
        raise ArtifactIntegrityError("Invalid artifact_sha256.json: missing 'members' object")
    return {k: str(v).lower() for k, v in members.items()}


def _load_thresholds(path: Path) -> dict[str, float]:
    thresholds: dict[str, float] = {}
    with path.open("r", encoding="utf-8", newline="") as f:
        reader = csv.reader(f)
        header = next(reader, None)
        if header is None or len(header) < 2:
            raise ArtifactIntegrityError("Invalid thresholds.csv header")
        for row in reader:
            if not row or len(row) < 2:
                continue
            raw_name = row[0].strip()
            if raw_name not in NOTEBOOK_TO_DETECTOR_ID:
                raise ArtifactIntegrityError(f"Unexpected detector in thresholds.csv: {raw_name}")
            thresholds[NOTEBOOK_TO_DETECTOR_ID[raw_name]] = float(row[1])
    missing = [d for d in DETECTOR_IDS if d not in thresholds]
    if missing:
        raise ArtifactIntegrityError(f"Missing thresholds for detectors: {missing}")
    return thresholds


def _load_xgb_booster(path: Path, expected_features: int) -> xgb.Booster:
    # Verify saved best_iteration & feature count directly from JSON metadata
    meta = json.loads(path.read_text(encoding="utf-8"))
    attrs = meta.get("learner", {}).get("attributes", {})
    best_iter = int(attrs.get("best_iteration", -1))
    if best_iter != XGB_BOOSTING_ROUNDS - 1:
        raise ArtifactIntegrityError(
            f"{path.name}: expected best_iteration={XGB_BOOSTING_ROUNDS - 1}, found {best_iter}"
        )

    booster = xgb.Booster()
    booster.load_model(str(path))
    if booster.num_features() != expected_features:
        raise ArtifactIntegrityError(
            f"{path.name}: expected {expected_features} features, found {booster.num_features()}"
        )
    return booster


def load_v5_bundle(
    artifacts_dir: Path,
    hash_manifest_path: Path,
    verify_hashes: bool = True,
    supported_area_id: str = "00000000-0000-4000-8000-000000000001",
    requested_device: str = "cpu",
    torch_num_threads: int = 2,
) -> V5ModelBundle:
    if not artifacts_dir.is_dir():
        raise ArtifactIntegrityError(f"V5 artifacts directory not found: {artifacts_dir}")

    expected_hashes = _load_expected_hashes(hash_manifest_path) if verify_hashes else {}
    actual_hashes: dict[str, str] = {}

    for filename in REQUIRED_RUNTIME_ARTIFACTS:
        p = artifacts_dir / filename
        if not p.is_file():
            raise ArtifactIntegrityError(f"Missing required V5 artifact: {p}")
        digest = sha256_file(p)
        if verify_hashes:
            expected = expected_hashes.get(filename)
            if expected is None:
                raise ArtifactIntegrityError(f"Artifact {filename} absent from {hash_manifest_path}")
            if digest != expected:
                raise ArtifactIntegrityError(
                    f"SHA-256 mismatch for {filename}: expected {expected}, got {digest}"
                )
        actual_hashes[filename] = digest

    # Load configuration.json
    config = json.loads((artifacts_dir / "configuration.json").read_text(encoding="utf-8"))
    if config.get("features") != ["NDVI", "NDRE", "NDWI", "SAVI"]:
        raise ArtifactIntegrityError(f"Unexpected V5 feature order: {config.get('features')}")
    if int(config.get("window", 0)) != 6 or int(config.get("min_valid", 0)) != 3:
        raise ArtifactIntegrityError("Unexpected V5 window/min_valid configuration")

    # Load seasonal_reference.npz and align pixels.csv strictly by source pixel_id
    with np.load(artifacts_dir / "seasonal_reference.npz", allow_pickle=False) as npz:
        reference = np.asarray(npz["reference"], dtype=np.float32)
        scale = np.asarray(npz["scale"], dtype=np.float32)
        source_pixel_ids = np.asarray(npz["pixel_id"], dtype=str)

    if reference.ndim != 3 or reference.shape[1:] != (52, 4) or scale.shape != reference.shape:
        raise ArtifactIntegrityError(f"Invalid seasonal_reference.npz shapes: {reference.shape}, {scale.shape}")
    if len(source_pixel_ids) != reference.shape[0]:
        raise ArtifactIntegrityError("pixel_id count mismatch in seasonal_reference.npz")

    pixels_df = pd.read_csv(artifacts_dir / "pixels.csv", dtype={"pixel_id": "string", "split": "string"})
    if len(pixels_df) != len(source_pixel_ids):
        raise ArtifactIntegrityError(
            f"pixels.csv count ({len(pixels_df)}) != seasonal_reference pixel count ({len(source_pixel_ids)})"
        )
    pixels_df = pixels_df.set_index("pixel_id").reindex(source_pixel_ids)
    if pixels_df["longitude"].isna().any() or pixels_df["latitude"].isna().any():
        raise ArtifactIntegrityError("pixels.csv missing source_pixel_id entries present in seasonal_reference.npz")

    pixel_index = {str(pid): idx for idx, pid in enumerate(source_pixel_ids)}

    # Load thresholds (full precision)
    thresholds = _load_thresholds(artifacts_dir / "thresholds.csv")

    # Configure PyTorch CPU threads and device
    torch.set_num_threads(max(1, int(torch_num_threads)))
    device = resolve_device(requested_device)

    # Load scikit-learn models
    iso_forest = joblib.load(artifacts_dir / "Isolation_Forest.joblib")
    oc_svm = joblib.load(artifacts_dir / "One-Class_SVM.joblib")

    # Recreate exact DenseAE & LSTMAE architectures and load state dicts strictly
    dense_ae = DenseAE(
        window=int(config["window"]),
        features=len(config["features"]),
    )
    dense_state = torch.load(artifacts_dir / "Autoencoder.pt", map_location=device, weights_only=True)
    dense_ae.load_state_dict(dense_state, strict=True)
    dense_ae.to(device).eval()
    for param in dense_ae.parameters():
        param.requires_grad_(False)

    lstm_ae = LSTMAE(
        window=int(config["window"]),
        features=len(config["features"]),
        hidden=int(config.get("lstm_hidden", 48)),
        latent=int(config.get("lstm_latent", 12)),
    )
    lstm_state = torch.load(artifacts_dir / "LSTM-AE.pt", map_location=device, weights_only=True)
    lstm_ae.load_state_dict(lstm_state, strict=True)
    lstm_ae.to(device).eval()
    for param in lstm_ae.parameters():
        param.requires_grad_(False)

    # Load XGBoost JSON boosters (29 and 53 features, best_iteration=61 -> 62 rounds)
    xgb_no_weather = _load_xgb_booster(artifacts_dir / "XGBoost_sans_météo.json", expected_features=29)
    xgb_with_weather = _load_xgb_booster(artifacts_dir / "XGBoost_+_météo.json", expected_features=53)

    # Compute deterministic immutable manifestChecksum over artifacts + preprocessing config
    manifest_payload = {
        "modelVersion": "V5",
        "supportedAreaId": supported_area_id,
        "requiresWeather": True,
        "minHistoryYears": 2,
        "detectorIds": DETECTOR_IDS,
        "predictorIds": PREDICTOR_IDS,
        "xgbBoostingRounds": XGB_BOOSTING_ROUNDS,
        "preprocessing": {
            "features": config["features"],
            "window": int(config["window"]),
            "minValid": int(config["min_valid"]),
            "seasonRadius": int(config["season_radius"]),
            "floor": float(config["floor"]),
            "quantile": float(config["quantile"]),
            "calendar": "non_iso_jan1_52_weeks",
            "spatialCrs": "EPSG:32630",
            "spatialRadiusMeters": 30,
            "minConsensusFamilies": 3,
            "minSpatialNeighbors": 3,
            "pixelNominalAreaM2": 400,
        },
        "artifactSha256": {k: actual_hashes[k] for k in sorted(actual_hashes)},
    }
    raw_manifest_json = json.dumps(manifest_payload, sort_keys=True, separators=(",", ":"), ensure_ascii=True)
    manifest_checksum = hashlib.sha256(raw_manifest_json.encode("utf-8")).hexdigest()

    manifest_dto = ModelManifestDto(
        modelVersion="V5",
        manifestChecksum=manifest_checksum,
        description=(
            "OliveSmart V5 multi-detector Sentinel-2 + ERA5 weather ensemble "
            "(7 detectors across 6 families, 4 NDVI predictors, spatial consensus & sustained priority)"
        ),
        requiresWeather=True,
        minHistoryYears=2,
        detectorIds=list(DETECTOR_IDS),
        predictorIds=list(PREDICTOR_IDS),
        rawManifestJson=raw_manifest_json,
    )

    logger.info(
        "Loaded OliveSmart V5 model bundle: pixels=%d device=%s manifestChecksum=%s",
        len(source_pixel_ids),
        device,
        manifest_checksum,
    )

    return V5ModelBundle(
        model_version="V5",
        manifest_checksum=manifest_checksum,
        manifest_dto=manifest_dto,
        supported_area_id=supported_area_id,
        configuration=config,
        artifact_hashes=actual_hashes,
        device=device,
        source_pixel_ids=source_pixel_ids,
        pixel_index=pixel_index,
        reference=reference,
        scale=scale,
        pixel_longitudes=pixels_df["longitude"].to_numpy(dtype=np.float64),
        pixel_latitudes=pixels_df["latitude"].to_numpy(dtype=np.float64),
        pixel_altitudes=pixels_df["altitude_m"].to_numpy(dtype=np.float32),
        pixel_splits=pixels_df["split"].to_numpy(dtype=str),
        isolation_forest=iso_forest,
        one_class_svm=oc_svm,
        dense_autoencoder=dense_ae,
        lstm_autoencoder=lstm_ae,
        xgb_no_weather=xgb_no_weather,
        xgb_with_weather=xgb_with_weather,
        thresholds=thresholds,
    )
