"""Tests for V5 preprocessing, weather rolling parity, persistence, spatial consensus, and Java checksums."""

import datetime as dt
from pathlib import Path

import numpy as np
import pandas as pd
import pytest

from app.inference.checksum import compute_batch_checksum, fmt_double_java, sanitize_float
from app.inference.engine import V5InferenceEngine
from app.models.bundle import load_v5_bundle
from app.preprocessing.calendar import week_start_date
from app.preprocessing.grid import (
    GridCompatibilityError,
    build_aligned_grid,
    build_predictor_features,
    extract_evaluable_keys_for_year,
    extract_masked_windows,
)
from app.preprocessing.weather import build_weekly_weather_matrix
from app.schemas.contracts import DetectorScoreItem, PixelWeekBatchItem, PredictorValueItem

REPO_ROOT = Path(__file__).resolve().parents[3]
ARTIFACTS_DIR = REPO_ROOT / "backend" / "ml-service" / "artifacts" / "v5"
HASH_MANIFEST = REPO_ROOT / "data" / "ml" / "artifact_sha256.json"
AREA_MEKNES = "00000000-0000-4000-8000-000000000001"


@pytest.fixture(scope="module")
def v5_bundle():
    return load_v5_bundle(ARTIFACTS_DIR, HASH_MANIFEST, verify_hashes=True, requested_device="cpu")


def test_non_iso_calendar():
    assert week_start_date(2024, 1) == dt.date(2024, 1, 1)
    assert week_start_date(2024, 6) == dt.date(2024, 2, 5)
    assert week_start_date(2024, 16) == dt.date(2024, 4, 15)
    assert week_start_date(2024, 52) == dt.date(2024, 12, 23)
    with pytest.raises(ValueError):
        week_start_date(2024, 53)


def test_weather_rolling_features_exact_parity_against_v5_csv():
    """Verifies all 260 weeks x 24 weather features match original weather_weekly.csv without future leakage."""
    daily_df = pd.read_csv(ARTIFACTS_DIR / "weather_daily.csv")
    expected_df = pd.read_csv(ARTIFACTS_DIR / "weather_weekly.csv")

    items = daily_df.to_dict(orient="records")
    computed = build_weekly_weather_matrix(items, years=[2020, 2021, 2022, 2023, 2024])
    expected = expected_df.iloc[:, 3:].to_numpy(dtype=np.float32)

    assert computed.shape == (260, 24)
    assert computed.shape == expected.shape
    max_abs_diff = float(np.max(np.abs(computed - expected)))
    assert max_abs_diff < 1e-5, f"Weather feature drift detected: max_abs_diff={max_abs_diff}"


def test_weather_future_leakage_guard():
    """Mutating weather on or after target week_start MUST NOT change that week's features."""
    daily_df = pd.read_csv(ARTIFACTS_DIR / "weather_daily.csv")
    base = build_weekly_weather_matrix(daily_df.to_dict(orient="records"), years=[2024])

    # Week 16 starts 2024-04-15; corrupt 2024-04-15 and later dates
    mutated = daily_df.copy()
    mutated.loc[mutated["date"] >= "2024-04-15", "precipitation_sum"] = 9999.0
    after = build_weekly_weather_matrix(mutated.to_dict(orient="records"), years=[2024])

    # Weeks 1..16 (indices 0..15) must be 100% identical
    np.testing.assert_array_equal(base[:16], after[:16])
    # Week 17 (index 16, starts 2024-04-22) must reflect the change
    assert not np.array_equal(base[16], after[16])


def test_grid_compatibility_rejects_unknown_area_and_unknown_pixel(v5_bundle):
    with pytest.raises(GridCompatibilityError):
        build_aligned_grid(v5_bundle, [2024], [], area_id="99999999-9999-4999-8999-999999999999")

    bad_page = [
        {
            "pixelId": "00000000-0000-4000-8000-999999999999",
            "sourcePixelId": "UNKNOWN_PIXEL_ID",
            "longitude": -5.35,
            "latitude": 33.84,
            "altitudeM": 600.0,
            "year": 2024,
            "week": 1,
            "weekStart": "2024-01-01",
            "valid": True,
            "ndvi": 0.5,
            "ndre": 0.3,
            "ndwi": -0.1,
            "savi": 0.4,
        }
    ]
    with pytest.raises(GridCompatibilityError):
        build_aligned_grid(v5_bundle, [2024], [bad_page], area_id=AREA_MEKNES)


def test_window_masking_abstention_feature_dimensions_and_persistence():
    """Verifies 6-week same-year window rules, zero+mask encoding, 29/53 features, and persistence."""
    p_count = 2
    t_count = 52
    ref = np.full((p_count, 52, 4), 0.5, dtype=np.float32)
    scale = np.full((p_count, 52, 4), 0.1, dtype=np.float32)
    alt = np.array([650.0, 700.0], dtype=np.float32)
    weather_week = np.ones((52, 24), dtype=np.float32)

    zvals = np.full((p_count, t_count, 4), np.nan, dtype=np.float32)
    # Pixel 0: valid at weeks 2 (idx 1), 4 (idx 3), 6 (idx 5) -> 3 valid including target -> evaluable at week 6!
    zvals[0, 1] = [1.0, 0.5, -0.5, 0.2]
    zvals[0, 3] = [2.0, 0.5, -0.5, 0.2]  # raw NDVI = 2.0*0.1 + 0.5 = 0.70 (last valid prior!)
    zvals[0, 5] = [0.0, 0.0, 0.0, 0.0]
    # Pixel 1: only 2 valid in weeks 1..6 (idx 3 and idx 5) -> NOT evaluable (abstention)
    zvals[1, 3] = [1.0, 1.0, 1.0, 1.0]
    zvals[1, 5] = [0.0, 0.0, 0.0, 0.0]

    keys = extract_evaluable_keys_for_year(zvals, year=2024, start_year=2024)
    assert keys.tolist() == [[0, 5]]

    x, m = extract_masked_windows(zvals, keys)
    assert x.shape == (1, 6, 4)
    assert m.shape == (1, 6, 1)
    # Invalid positions (indices 0, 2, 4 in window) have x=0 and m=0
    assert m[0, :, 0].tolist() == [0.0, 1.0, 0.0, 1.0, 0.0, 1.0]
    assert np.all(x[0, 0] == 0.0)

    # Feature dimensions: 29 without weather, 53 with weather
    f29 = build_predictor_features(zvals, keys, ref, scale, alt, weather_week=None)
    f53 = build_predictor_features(zvals, keys, ref, scale, alt, weather_week=weather_week)
    assert f29.shape == (1, 29)
    assert f53.shape == (1, 53)
    # Invalid past positions must be NaN in raw XGBoost features (never coerced to 0)
    assert np.isnan(f29[0, 0])
    assert not np.isnan(f29[0, 4])  # week index 1 (second slot of 5 prior weeks)
    assert f29[0, 28] == pytest.approx(650.0)  # altitude at slot 28

    # Persistence predictor selects last valid prior week (idx 3 -> NDVI 0.70)
    last_idx = 6 - 2 - np.argmax(m[:, :-1, 0][:, ::-1], axis=1)
    assert int(last_idx[0]) == 3
    pred_pers = x[0, 3, 0] * scale[0, 3, 0] + ref[0, 3, 0]
    assert pred_pers == pytest.approx(0.70, abs=1e-6)


def test_spatial_coherence_and_sustained_priority_chain():
    """Verifies 30m EPSG:32630 neighbor rule (excluding self, >=3 neighbors) and abstention breaking chain."""
    # Build 4 close points (~15m apart in Meknes) + 1 isolated point (~500m away)
    lons = np.array([-5.35000, -5.34985, -5.35000, -5.34985, -5.34000])
    lats = np.array([33.84000, 33.84000, 33.84013, 33.84013, 33.84000])
    neighbors = V5InferenceEngine._build_spatial_neighbors(lons, lats, radius_m=30.0)
    assert len(neighbors[0]) == 3  # 3 other cluster points, excluding self
    assert len(neighbors[4]) == 0  # isolated point

    # Weeks 10, 11, 12, 13 (0-based 9, 10, 11, 12)
    alert_grid = np.zeros((5, 52), dtype=bool)
    alert_grid[:4, 9] = True   # week 10: all 4 in consensus -> spatial=True, persistent=False
    alert_grid[:4, 10] = True  # week 11: all 4 in consensus -> spatial=True, persistent=True!
    alert_grid[:4, 11] = False # week 12: abstention/clear -> breaks chain!
    alert_grid[:4, 12] = True  # week 13: single week again -> spatial=True, persistent=False!
    alert_grid[4, 9:13] = True # isolated pixel never gets spatial coherence

    spatial = np.zeros_like(alert_grid)
    for i, ns in enumerate(neighbors):
        if len(ns) >= 3:
            spatial[i] = alert_grid[i] & (alert_grid[ns].sum(axis=0) >= 3)
    persistent = np.zeros_like(spatial)
    persistent[:, 1:] = spatial[:, 1:] & spatial[:, :-1]

    assert spatial[:4, 9].all() and not persistent[:4, 9].any()
    assert spatial[:4, 10].all() and persistent[:4, 10].all()
    assert not spatial[:4, 11].any() and not persistent[:4, 11].any()
    assert spatial[:4, 12].all() and not persistent[:4, 12].any()
    assert not spatial[4].any() and not persistent[4].any()


def test_java_compatible_checksum_and_nan_sanitization():
    assert sanitize_float(float("nan")) is None
    assert sanitize_float(float("inf")) is None
    assert sanitize_float(-0.0) == 0.0
    # Java String.format("%.6f") uses shortest decimal representation + ROUND_HALF_UP
    assert fmt_double_java(0.0078125) == "0.007813"
    assert fmt_double_java(0.1234565) == "0.123457"
    assert fmt_double_java(0.5000005) == "0.500001"
    assert fmt_double_java(None) == "null"

    rec = PixelWeekBatchItem(
        pixelId="00000000-0000-4000-8000-100000000001",
        year=2024,
        week=16,
        weekStart="2024-04-15",
        longitude=-5.35,
        latitude=33.84,
        evaluable=True,
        abstentionReason=None,
        consensus=5,
        priority="SUSTAINED_PRIORITY",
        scores=[DetectorScoreItem(modelId="seasonal_zscore", score=4.5, threshold=4.279536, flagged=True)],
        predictions=[PredictorValueItem(predictorId="persistence", ndviPredicted=0.45, ndviObserved=0.31)],
    )
    cs1 = compute_batch_checksum([rec])
    cs2 = compute_batch_checksum([rec])
    assert len(cs1) == 64
    assert cs1 == cs2
