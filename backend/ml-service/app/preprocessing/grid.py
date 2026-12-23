"""
Exact V5 pixel-by-week grid reconstruction, sourcePixelId alignment,
seasonal normalization, and 6-week same-year masked window construction
reproduced from Cells 3, 6, 9, and 15 of OliveSmart_Meknes_Pixels_Weather_v5.ipynb.
"""

from dataclasses import dataclass
from typing import Any, Iterable

import numpy as np

from app.models.bundle import V5ModelBundle
from app.preprocessing.calendar import week_start_date

WINDOW_SIZE = 6
MIN_VALID = 3
FEATURE_COUNT = 4


class GridCompatibilityError(ValueError):
    """Raised when a dataset is incompatible with the V5 model study grid."""


@dataclass
class PreparedGrid:
    """
    Memory-efficient NumPy representation of observations for one or more full calendar years.
    Pixels are indexed strictly in bundle.source_pixel_ids order (0..P-1).
    Time index t = (year - start_year) * 52 + (week - 1), shape T = len(years) * 52.
    """

    years: list[int]
    start_year: int
    values: np.ndarray  # float32 (P, T, 4) — NaN where absent OR invalid
    present: np.ndarray  # bool (P, T) — True if observation row existed in dataset
    valid_obs: np.ndarray  # bool (P, T) — True if valid observation with finite 4 indices
    zvals: np.ndarray  # float32 (P, T, 4) — (values - ref) / scale
    pixel_uuids: list[str]  # length P — Java pixel UUID aligned to bundle.source_pixel_ids
    longitudes: np.ndarray  # float64 (P,)
    latitudes: np.ndarray  # float64 (P,)
    altitudes: np.ndarray  # float32 (P,)


def build_aligned_grid(
    bundle: V5ModelBundle,
    years: list[int],
    observation_pages: Iterable[list[dict[str, Any]]],
    area_id: str,
) -> PreparedGrid:
    """
    Validates study area and pixel grid compatibility, aligns every record by
    sourcePixelId (NEVER by API response order), preserves absent vs invalid distinction,
    and computes seasonal z-normalized values using saved seasonal_reference.npz.
    """
    if area_id != bundle.supported_area_id:
        raise GridCompatibilityError(
            f"Unsupported study area '{area_id}' for V5 model (supported: '{bundle.supported_area_id}')"
        )
    if not years:
        raise GridCompatibilityError("At least one year is required")

    sorted_years = sorted(set(years))
    if sorted_years != list(range(sorted_years[0], sorted_years[-1] + 1)):
        raise GridCompatibilityError(f"Years must be contiguous, got {sorted_years}")

    start_year = sorted_years[0]
    p_count = len(bundle.source_pixel_ids)
    t_count = len(sorted_years) * 52

    values = np.full((p_count, t_count, FEATURE_COUNT), np.nan, dtype=np.float32)
    present = np.zeros((p_count, t_count), dtype=bool)
    valid_obs = np.zeros((p_count, t_count), dtype=bool)
    pixel_uuids: list[str] = [""] * p_count
    longitudes = bundle.pixel_longitudes.copy()
    latitudes = bundle.pixel_latitudes.copy()
    altitudes = bundle.pixel_altitudes.copy()

    pixel_index = bundle.pixel_index
    seen_pixels = np.zeros(p_count, dtype=bool)
    year_set = set(sorted_years)

    for page in observation_pages:
        for rec in page:
            src_id = rec.get("sourcePixelId")
            if src_id is None or src_id not in pixel_index:
                raise GridCompatibilityError(
                    f"Unknown sourcePixelId '{src_id}' not present in V5 seasonal_reference grid"
                )
            p = pixel_index[src_id]

            y = int(rec["year"])
            w = int(rec["week"])
            if y not in year_set or w < 1 or w > 52:
                continue

            # Validate non-ISO weekStart if provided
            ws = rec.get("weekStart")
            if ws is not None and str(ws) != week_start_date(y, w).isoformat():
                raise GridCompatibilityError(
                    f"Non-ISO calendar mismatch for pixel {src_id} {y}-W{w}: got {ws}"
                )

            t = (y - start_year) * 52 + (w - 1)
            if present[p, t]:
                raise GridCompatibilityError(
                    f"Duplicate observation for pixel {src_id} at {y}-W{w}"
                )
            present[p, t] = True

            if not seen_pixels[p]:
                pixel_uuids[p] = str(rec["pixelId"])
                if rec.get("longitude") is not None:
                    longitudes[p] = float(rec["longitude"])
                if rec.get("latitude") is not None:
                    latitudes[p] = float(rec["latitude"])
                if rec.get("altitudeM") is not None:
                    altitudes[p] = np.float32(rec["altitudeM"])
                seen_pixels[p] = True

            if rec.get("valid") is True:
                ndvi = rec.get("ndvi")
                ndre = rec.get("ndre")
                ndwi = rec.get("ndwi")
                savi = rec.get("savi")
                if ndvi is not None and ndre is not None and ndwi is not None and savi is not None:
                    arr = np.array([ndvi, ndre, ndwi, savi], dtype=np.float32)
                    if np.isfinite(arr).all():
                        values[p, t] = arr
                        valid_obs[p, t] = True

    if not seen_pixels.all():
        missing_count = int((~seen_pixels).sum())
        raise GridCompatibilityError(
            f"Dataset is missing {missing_count} of {p_count} V5 reference pixels"
        )

    # Seasonal normalization using saved reference & scale (shape: (P, 52, 4))
    week_mod = np.arange(t_count) % 52
    zvals = (values - bundle.reference[:, week_mod, :]) / bundle.scale[:, week_mod, :]

    return PreparedGrid(
        years=sorted_years,
        start_year=start_year,
        values=values,
        present=present,
        valid_obs=valid_obs,
        zvals=zvals.astype(np.float32, copy=False),
        pixel_uuids=pixel_uuids,
        longitudes=longitudes,
        latitudes=latitudes,
        altitudes=altitudes,
    )


def extract_evaluable_keys_for_year(zvals: np.ndarray, year: int, start_year: int) -> np.ndarray:
    """
    Exact reproduction of Cell 9 window_keys(arr, year):
    - 6-week window strictly inside the same calendar year (weeks 6..52 only)
    - Target week must have finite normalized 4-feature vector
    - At least MIN_VALID (3) valid normalized observations in the 6-week window
      (which guarantees >= 2 valid previous observations)
    Returns int32 array of shape (N, 2) with columns [p, t].
    """
    a = (year - start_year) * 52
    m = np.isfinite(zvals[:, a : a + 52]).all(axis=-1)
    counts = np.lib.stride_tricks.sliding_window_view(m, WINDOW_SIZE, axis=1).sum(axis=-1)
    eligible = (counts >= MIN_VALID) & m[:, WINDOW_SIZE - 1 :]
    p, t_rel = np.where(eligible)
    return np.column_stack([p, t_rel + a + WINDOW_SIZE - 1]).astype(np.int32)


def extract_masked_windows(zvals: np.ndarray, keys: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """
    Exact reproduction of Cell 9 windows(arr, keys):
    - Returns (x, m) where x has shape (N, 6, 4) float32 and m has shape (N, 6, 1) float32.
    - Invalid positions receive x=0.0 and m=0.0 (separate validity mask prevents
      treating 0 as a valid observation).
    """
    p, t = keys.T
    idx = t[:, None] - np.arange(WINDOW_SIZE - 1, -1, -1)[None, :]
    x = zvals[p[:, None], idx]
    m = np.isfinite(x).all(axis=-1, keepdims=True)
    return np.where(m, x, 0.0).astype(np.float32), m.astype(np.float32)


def build_predictor_features(
    zvals: np.ndarray,
    keys: np.ndarray,
    reference: np.ndarray,
    scale: np.ndarray,
    altitudes: np.ndarray,
    weather_week: np.ndarray | None = None,
) -> np.ndarray:
    """
    Exact reproduction of Cell 15 predictor_features(arr, k, use_weather):
    - 20 past raw indices (5 prior weeks x 4 features [NDVI, NDRE, NDWI, SAVI], NaN where invalid)
    - 5 validity mask floats (prior 5 weeks)
    - sin(2*pi*(t%52)/52)
    - cos(2*pi*(t%52)/52)
    - seasonal median NDVI at target week: ref[p, t%52, 0]
    - pixel altitude_m
    - (+ 24 rolling weather features if weather_week is supplied -> 53 total, else 29)
    """
    x, m = extract_masked_windows(zvals, keys)
    p, t = keys.T
    lag = t[:, None] - np.arange(WINDOW_SIZE - 1, 0, -1)[None, :]
    past = x[:, :-1] * scale[p[:, None], lag % 52] + reference[p[:, None], lag % 52]
    past = np.where(m[:, :-1].astype(bool), past, np.nan)
    phase = 2.0 * np.pi * (t % 52) / 52.0
    base = np.column_stack(
        [
            past.reshape(len(keys), -1),
            m[:, :-1, 0],
            np.sin(phase),
            np.cos(phase),
            reference[p, t % 52, 0],
            altitudes[p],
        ]
    )
    if weather_week is not None:
        base = np.column_stack([base, weather_week[t]])
    return base.astype(np.float32)


def classify_abstention_reason(
    grid: PreparedGrid,
    reference: np.ndarray,
    p: int,
    t: int,
) -> str:
    """Distinguishes absent observations, invalid observations, missing reference, and window history."""
    week = (t % 52) + 1
    if week < WINDOW_SIZE:
        return "WEEK_LT_WINDOW"
    if not grid.present[p, t]:
        return "MISSING_OBSERVATION"
    if not grid.valid_obs[p, t]:
        return "INVALID_OBSERVATION"
    if not np.isfinite(reference[p, t % 52]).all():
        return "MISSING_SEASONAL_REFERENCE"
    return "INSUFFICIENT_WINDOW_HISTORY"
