"""
Exact V5 rolling ERA5 weather feature builder reproduced from Cell 11 of
OliveSmart_Meknes_Pixels_Weather_v5.ipynb.

Horizons: 7, 30, 60, 90 days ending strictly one day before target week_start
(zero future leakage). Feature ordering matches weather_weekly.csv exactly:
for each horizon in [7, 30, 60, 90]:
  temperature_2m_mean_{d}d (mean)
  temperature_2m_max_{d}d  (mean)
  precipitation_sum_{d}d   (sum)
  et0_fao_evapotranspiration_{d}d (sum)
  balance_{d}d             (sum of precipitation - et0)
  dry_days_{d}d            (count of valid days with precipitation < 1.0 mm)
Total: 24 float32 features per week.
"""

from typing import Any

import numpy as np
import pandas as pd

from app.preprocessing.calendar import build_year_calendar

WEATHER_VARS = [
    "temperature_2m_mean",
    "temperature_2m_max",
    "precipitation_sum",
    "et0_fao_evapotranspiration",
]
HORIZONS = [7, 30, 60, 90]


def build_weekly_weather_matrix(
    weather_items: list[dict[str, Any]],
    years: list[int],
    require_complete_for_years: bool = True,
) -> np.ndarray:
    """
    Converts Observation Service /internal/datasets/{id}/weather items (or daily CSV dicts)
    into a float32 array of shape (len(years) * 52, 24).
    """
    if not weather_items:
        raise ValueError("Weather data is required for V5 inference but no daily weather records were returned")

    rows: list[dict[str, Any]] = []
    for item in weather_items:
        # Support both Java camelCase DTOs and original snake_case CSV columns
        date_val = item.get("date")
        rows.append(
            {
                "date": date_val,
                "temperature_2m_mean": (
                    item["temperature2mMean"]
                    if "temperature2mMean" in item
                    else item.get("temperature_2m_mean")
                ),
                "temperature_2m_max": (
                    item["temperature2mMax"]
                    if "temperature2mMax" in item
                    else item.get("temperature_2m_max")
                ),
                "precipitation_sum": (
                    item["precipitationSum"]
                    if "precipitationSum" in item
                    else item.get("precipitation_sum")
                ),
                "et0_fao_evapotranspiration": (
                    item["et0FaoEvapotranspiration"]
                    if "et0FaoEvapotranspiration" in item
                    else item.get("et0_fao_evapotranspiration")
                ),
            }
        )

    weather = pd.DataFrame(rows)
    weather["date"] = pd.to_datetime(weather["date"], errors="raise")
    if weather["date"].duplicated().any():
        raise ValueError("Duplicate dates encountered in daily weather records")

    weather = weather.set_index("date").sort_index().asfreq("D")
    weather = weather[WEATHER_VARS].apply(pd.to_numeric, errors="coerce")

    cal_entries = build_year_calendar(years)
    target_prev_dates = pd.DatetimeIndex([pd.Timestamp(d) - pd.Timedelta(days=1) for _, _, d in cal_entries])

    wf: dict[str, np.ndarray] = {}
    balance_daily = weather["precipitation_sum"] - weather["et0_fao_evapotranspiration"]
    dry_days_daily = (
        weather["precipitation_sum"].lt(1).where(weather["precipitation_sum"].notna()).astype(float)
    )

    for days in HORIZONS:
        for var in WEATHER_VARS:
            roll = weather[var].rolling(days, min_periods=days)
            agg = roll.sum() if var in WEATHER_VARS[2:] else roll.mean()
            wf[f"{var}_{days}d"] = agg.reindex(target_prev_dates).to_numpy()
        wf[f"balance_{days}d"] = balance_daily.rolling(days, min_periods=days).sum().reindex(target_prev_dates).to_numpy()
        wf[f"dry_days_{days}d"] = dry_days_daily.rolling(days, min_periods=days).sum().reindex(target_prev_dates).to_numpy()

    wframe = pd.DataFrame(wf)
    if require_complete_for_years:
        # Match notebook: historical years <= 2024 must have finite weather features
        cal_years = np.array([y for y, _, _ in cal_entries])
        hist_mask = cal_years <= 2024
        if hist_mask.any() and not np.isfinite(wframe.loc[hist_mask].to_numpy()).all():
            raise ValueError("Incomplete weather coverage for requested period (NaN in rolling weather features)")

    return wframe.to_numpy(dtype=np.float32)
