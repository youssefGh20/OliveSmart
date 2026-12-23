"""Tests for trusted V5 artifact loading, integrity verification, readiness, and JWT-protected /internal/models."""

import datetime as dt
import shutil
from pathlib import Path

import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app
from app.models.bundle import (
    ArtifactIntegrityError,
    DETECTOR_IDS,
    PREDICTOR_IDS,
    load_v5_bundle,
)
from app.security.jwt_auth import InternalJwtVerifier

REPO_ROOT = Path(__file__).resolve().parents[3]
ARTIFACTS_DIR = REPO_ROOT / "backend" / "ml-service" / "artifacts" / "v5"
HASH_MANIFEST = REPO_ROOT / "data" / "ml" / "artifact_sha256.json"
TEST_ISSUER = "http://test-auth.olivesmart.local"


@pytest.fixture(scope="module")
def rsa_keys():
    priv = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    return priv, priv.public_key()


@pytest.fixture(scope="module")
def v5_bundle():
    return load_v5_bundle(
        artifacts_dir=ARTIFACTS_DIR,
        hash_manifest_path=HASH_MANIFEST,
        verify_hashes=True,
        requested_device="cpu",
    )


def _mint_jwt(private_key, claims: dict) -> str:
    now = dt.datetime.now(dt.timezone.utc)
    base = {
        "iss": TEST_ISSUER,
        "sub": "analysis-service-client",
        "aud": "olivesmart-internal",
        "iat": int(now.timestamp()),
        "exp": int((now + dt.timedelta(minutes=5)).timestamp()),
        "token_kind": "service",
        "scope": "model:read",
    }
    base.update(claims)
    return jwt.encode(base, private_key, algorithm="RS256", headers={"kid": "test-kid"})


def test_v5_bundle_loads_and_verifies_all_artifacts(v5_bundle):
    assert v5_bundle.model_version == "V5"
    assert len(v5_bundle.manifest_checksum) == 64
    assert v5_bundle.reference.shape == (11173, 52, 4)
    assert v5_bundle.scale.shape == (11173, 52, 4)
    assert len(v5_bundle.source_pixel_ids) == 11173
    assert v5_bundle.manifest_dto.detectorIds == DETECTOR_IDS
    assert v5_bundle.manifest_dto.predictorIds == PREDICTOR_IDS
    assert "persistence" not in v5_bundle.manifest_dto.detectorIds
    assert "persistence" in v5_bundle.manifest_dto.predictorIds
    assert v5_bundle.manifest_dto.requiresWeather is True
    assert v5_bundle.manifest_dto.minHistoryYears == 2

    # Neural networks must be in eval mode with gradients disabled
    assert not v5_bundle.dense_autoencoder.training
    assert not v5_bundle.lstm_autoencoder.training
    assert all(not p.requires_grad for p in v5_bundle.dense_autoencoder.parameters())
    assert all(not p.requires_grad for p in v5_bundle.lstm_autoencoder.parameters())

    # Full-precision thresholds loaded verbatim from thresholds.csv
    assert v5_bundle.thresholds["seasonal_zscore"] == pytest.approx(4.27953577041626, rel=0, abs=1e-15)
    assert v5_bundle.thresholds["isolation_forest"] == pytest.approx(0.5555931573195046, rel=0, abs=1e-15)
    assert v5_bundle.thresholds["one_class_svm"] == pytest.approx(3.1322940938012267, rel=0, abs=1e-15)
    assert v5_bundle.thresholds["dense_autoencoder"] == pytest.approx(0.9016739130020142, rel=0, abs=1e-15)
    assert v5_bundle.thresholds["lstm_autoencoder"] == pytest.approx(0.5165461897850037, rel=0, abs=1e-15)
    assert v5_bundle.thresholds["xgboost_no_weather"] == pytest.approx(3.2623791694641113, rel=0, abs=1e-15)
    assert v5_bundle.thresholds["xgboost_with_weather"] == pytest.approx(2.909170389175415, rel=0, abs=1e-15)


def test_corrupted_artifact_fails_integrity_and_readiness(tmp_path: Path):
    bad_dir = tmp_path / "bad_v5"
    bad_dir.mkdir()
    shutil.copy2(ARTIFACTS_DIR / "configuration.json", bad_dir / "configuration.json")
    (bad_dir / "configuration.json").write_text('{"tampered": true}', encoding="utf-8")

    with pytest.raises(ArtifactIntegrityError):
        load_v5_bundle(bad_dir, HASH_MANIFEST, verify_hashes=True)

    cfg = Settings(
        OLIVE_ML_ARTIFACTS_DIR=bad_dir,
        OLIVE_ML_HASH_MANIFEST=HASH_MANIFEST,
        OLIVE_ML_VERIFY_HASHES=True,
        OLIVE_ML_WORKER_ENABLED=False,
    )
    app = create_app(settings=cfg, start_worker=False)
    with TestClient(app) as client:
        resp = client.get("/health")
        assert resp.status_code == 503


def test_internal_models_jwt_security_and_metadata_response(v5_bundle, rsa_keys):
    priv, pub = rsa_keys
    verifier = InternalJwtVerifier(issuer=TEST_ISSUER, audience="olivesmart-internal", public_key=pub)
    app = create_app(bundle=v5_bundle, jwt_verifier=verifier, start_worker=False)

    with TestClient(app) as client:
        # Health & metrics accessible locally
        assert client.get("/health").status_code == 200
        assert client.get("/health").json()["modelVersion"] == "V5"
        assert client.get("/metrics").status_code == 200

        # Missing token -> 401
        assert client.get("/internal/models").status_code == 401

        # Expired token -> 401
        expired = _mint_jwt(
            priv,
            {"exp": int((dt.datetime.now(dt.timezone.utc) - dt.timedelta(minutes=2)).timestamp())},
        )
        assert client.get("/internal/models", headers={"Authorization": f"Bearer {expired}"}).status_code == 401

        # Wrong audience -> 401
        wrong_aud = _mint_jwt(priv, {"aud": "olivesmart-api"})
        assert client.get("/internal/models", headers={"Authorization": f"Bearer {wrong_aud}"}).status_code == 401

        # Human token rejected -> 401
        human_tok = _mint_jwt(priv, {"token_kind": "user", "roles": ["ADMIN"]})
        assert client.get("/internal/models", headers={"Authorization": f"Bearer {human_tok}"}).status_code == 401

        # Service token without model:read -> 403
        wrong_scope = _mint_jwt(priv, {"scope": "dataset:read"})
        assert client.get("/internal/models", headers={"Authorization": f"Bearer {wrong_scope}"}).status_code == 403

        # Valid service token with model:read -> 200
        valid_tok = _mint_jwt(priv, {"scope": "access:read dataset:read model:read"})
        resp = client.get("/internal/models", headers={"Authorization": f"Bearer {valid_tok}"})
        assert resp.status_code == 200
        body = resp.json()
        assert isinstance(body, list) and len(body) == 1
        entry = body[0]
        assert entry["modelVersion"] == "V5"
        assert entry["manifestChecksum"] == v5_bundle.manifest_checksum
        assert entry["requiresWeather"] is True
        assert entry["minHistoryYears"] == 2
        assert len(entry["detectorIds"]) == 7
        assert len(entry["predictorIds"]) == 4
        assert "weights" not in entry
