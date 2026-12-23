"""
OliveSmart V5 Scientific Inference Engine.
Reproduces Cells 15, 17, and 23 of OliveSmart_Meknes_Pixels_Weather_v5.ipynb:
- 7 anomaly detectors (6 detector families; XGBoost variants combined by OR)
- 4 raw NDVI predictors (Seasonal median, Persistence, XGBoost no weather, XGBoost + weather)
- Spatial coherence in EPSG:32630 (30 m radius, excluding self, >= 3 neighbors in consensus)
- Sustained priority (spatial coherence in current AND preceding week; abstentions break chain)
- Real prediction MAE/RMSE metrics (never fabricated accuracy/precision/recall/F1)
"""

from dataclasses import dataclass
from typing import Callable, Iterator, Optional

import numpy as np
import torch
import xgboost as xgb
from pyproj import Transformer
from scipy.spatial import cKDTree

from app.inference.checksum import sanitize_float
from app.models.bundle import DETECTOR_IDS, PREDICTOR_IDS, V5ModelBundle, XGB_BOOSTING_ROUNDS
from app.preprocessing.calendar import week_start_date
from app.preprocessing.grid import (
    PreparedGrid,
    WINDOW_SIZE,
    build_predictor_features,
    classify_abstention_reason,
    extract_evaluable_keys_for_year,
    extract_masked_windows,
)
from app.schemas.contracts import (
    DetectorScoreItem,
    MetricItem,
    PixelWeekBatchItem,
    PredictorValueItem,
)

PRIORITY_SUSTAINED = "SUSTAINED_PRIORITY"
PIXEL_NOMINAL_AREA_HA = 0.04  # 20m x 20m = 400 m^2 = 0.04 ha

NON_XGB_DETECTORS = [
    "seasonal_zscore",
    "isolation_forest",
    "one_class_svm",
    "dense_autoencoder",
    "lstm_autoencoder",
]
XGB_DETECTORS = ["xgboost_no_weather", "xgboost_with_weather"]


@dataclass
class YearInferenceResult:
    """Compact NumPy arrays holding all V5 inference results for one full calendar year (P x 52)."""

    year: int
    keys: np.ndarray  # int32 (N, 2) -> [p, t_in_grid]
    evaluable_grid: np.ndarray  # bool (P, 52)
    key_index_grid: np.ndarray  # int32 (P, 52), -1 where not evaluable
    scores: dict[str, np.ndarray]  # detector_id -> float64/float32 (N,)
    flags: dict[str, np.ndarray]  # detector_id -> bool (N,)
    predictions: dict[str, np.ndarray]  # predictor_id -> float32 (N,)
    ndvi_observed: np.ndarray  # float32 (N,)
    family_votes: np.ndarray  # int16 (N,) in 0..6
    consensus_grid: np.ndarray  # bool (P, 52) — family_votes >= 3
    spatial_grid: np.ndarray  # bool (P, 52) — consensus & >= 3 neighbors within 30m
    priority_grid: np.ndarray  # bool (P, 52) — sustained priority (w and w-1)


class V5InferenceEngine:
    """Stateless scientific execution engine bound to a verified V5ModelBundle."""

    def __init__(self, bundle: V5ModelBundle, chunk_size: int = 8192) -> None:
        self.bundle = bundle
        self.chunk_size = max(512, int(chunk_size))
        self._neighbors = self._build_spatial_neighbors(
            bundle.pixel_longitudes, bundle.pixel_latitudes, radius_m=30.0
        )

    @staticmethod
    def _build_spatial_neighbors(
        longitudes: np.ndarray, latitudes: np.ndarray, radius_m: float = 30.0
    ) -> list[np.ndarray]:
        transformer = Transformer.from_crs("EPSG:4326", "EPSG:32630", always_xy=True)
        x_utm, y_utm = transformer.transform(longitudes, latitudes)
        xy = np.column_stack([x_utm, y_utm])
        raw_neighbors = cKDTree(xy).query_ball_point(xy, radius_m)
        return [np.array([j for j in ns if j != i], dtype=np.int32) for i, ns in enumerate(raw_neighbors)]

    def run_year(
        self,
        grid: PreparedGrid,
        weather_week: np.ndarray,
        year: int,
        on_chunk_progress: Optional[Callable[[float], None]] = None,
    ) -> YearInferenceResult:
        """
        Executes all 7 detectors, 4 predictors, 6-family consensus, 30 m spatial coherence,
        and 2-week sustained priority across the entire 11,173 x 52 grid of `year`.
        """
        p_count = len(self.bundle.source_pixel_ids)
        keys = extract_evaluable_keys_for_year(grid.zvals, year, grid.start_year)
        n = len(keys)

        scores_acc: dict[str, list[np.ndarray]] = {d: [] for d in DETECTOR_IDS}
        preds_acc: dict[str, list[np.ndarray]] = {p: [] for p in PREDICTOR_IDS}
        obs_acc: list[np.ndarray] = []

        ref = self.bundle.reference
        scale = self.bundle.scale
        alt = grid.altitudes
        device = self.bundle.device

        for start in range(0, n, self.chunk_size):
            end = min(start + self.chunk_size, n)
            kk = keys[start:end]
            p, t = kk.T
            w_mod = t % 52

            x, m = extract_masked_windows(grid.zvals, kk)
            xx = np.concatenate([x, m], axis=-1)  # (B, 6, 5) float32
            ff = xx.reshape(len(kk), -1)  # (B, 30) float32

            # 1. Seasonal Z-score: max(-z_NDVI, -z_NDRE)
            scores_acc["seasonal_zscore"].append(np.maximum(-x[:, -1, 0], -x[:, -1, 1]))

            # 2. Isolation Forest: -score_samples
            scores_acc["isolation_forest"].append(-self.bundle.isolation_forest.score_samples(ff))

            # 3. One-Class SVM: -decision_function
            scores_acc["one_class_svm"].append(-self.bundle.one_class_svm.decision_function(ff))

            # 4 & 5. Dense Autoencoder & LSTM-AE (eval mode, no gradients)
            with torch.no_grad():
                tx = torch.from_numpy(xx).to(device)
                pred_dense = self.bundle.dense_autoencoder(tx)[:, -1, :].cpu().numpy()
                scores_acc["dense_autoencoder"].append(((pred_dense - x[:, -1, :]) ** 2).mean(axis=1))

                pred_lstm = self.bundle.lstm_autoencoder(tx)[:, -1, :].cpu().numpy()
                scores_acc["lstm_autoencoder"].append(((pred_lstm - x[:, -1, :]) ** 2).mean(axis=1))

            # Observed NDVI reconstructed cleanly to match notebook Cell 17 arithmetic
            actual_ndvi_reconstructed = x[:, -1, 0] * scale[p, w_mod, 0] + ref[p, w_mod, 0]
            actual_ndvi_raw = grid.values[p, t, 0]
            obs_acc.append(actual_ndvi_raw.astype(np.float32))

            # Predictor 1: Seasonal median NDVI
            preds_acc["seasonal_median"].append(ref[p, w_mod, 0].astype(np.float32))

            # Predictor 2: Persistence (last valid NDVI among 5 previous weeks)
            last_idx = WINDOW_SIZE - 2 - np.argmax(m[:, :-1, 0][:, ::-1], axis=1)
            lag_t = t - WINDOW_SIZE + 1 + last_idx
            pred_pers = (
                x[np.arange(len(kk)), last_idx, 0] * scale[p, lag_t % 52, 0]
                + ref[p, lag_t % 52, 0]
            )
            preds_acc["persistence"].append(pred_pers.astype(np.float32))

            # 6 & 7. XGBoost without weather (29 features) and with weather (53 features)
            # Both use exact first 62 boosting rounds (best_iteration=61 -> iteration_range=(0, 62))
            feats_no_w = build_predictor_features(grid.zvals, kk, ref, scale, alt, weather_week=None)
            pred_xgb_no_w = self.bundle.xgb_no_weather.predict(
                xgb.DMatrix(feats_no_w), iteration_range=(0, XGB_BOOSTING_ROUNDS)
            ).astype(np.float32)
            preds_acc["xgboost_no_weather"].append(pred_xgb_no_w)
            scores_acc["xgboost_no_weather"].append(
                (pred_xgb_no_w - actual_ndvi_reconstructed) / scale[p, w_mod, 0]
            )

            feats_with_w = build_predictor_features(grid.zvals, kk, ref, scale, alt, weather_week=weather_week)
            pred_xgb_with_w = self.bundle.xgb_with_weather.predict(
                xgb.DMatrix(feats_with_w), iteration_range=(0, XGB_BOOSTING_ROUNDS)
            ).astype(np.float32)
            preds_acc["xgboost_with_weather"].append(pred_xgb_with_w)
            scores_acc["xgboost_with_weather"].append(
                (pred_xgb_with_w - actual_ndvi_reconstructed) / scale[p, w_mod, 0]
            )

            if on_chunk_progress is not None and n > 0:
                on_chunk_progress(end / n)

        scores = {
            d: (np.concatenate(v) if v else np.array([], dtype=np.float64))
            for d, v in scores_acc.items()
        }
        predictions = {
            pid: (np.concatenate(v) if v else np.array([], dtype=np.float32))
            for pid, v in preds_acc.items()
        }
        ndvi_observed = np.concatenate(obs_acc) if obs_acc else np.array([], dtype=np.float32)

        # Apply original full-precision thresholds from thresholds.csv (strictly >)
        flags = {d: (scores[d] > self.bundle.thresholds[d]) for d in DETECTOR_IDS}

        # 6 detector families: 5 non-XGBoost + 1 combined XGBoost OR family
        non_xgb_sum = np.zeros(n, dtype=np.int16)
        for d in NON_XGB_DETECTORS:
            non_xgb_sum += flags[d].astype(np.int16)
        xgb_family_vote = (flags["xgboost_no_weather"] | flags["xgboost_with_weather"]).astype(np.int16)
        family_votes = (non_xgb_sum + xgb_family_vote).astype(np.int16)

        # Project onto full (P, 52) study grid for spatial coherence & sustained priority
        evaluable_grid = np.zeros((p_count, 52), dtype=bool)
        key_index_grid = np.full((p_count, 52), -1, dtype=np.int32)
        consensus_grid = np.zeros((p_count, 52), dtype=bool)

        if n > 0:
            p_all = keys[:, 0]
            w_all = keys[:, 1] % 52
            evaluable_grid[p_all, w_all] = True
            key_index_grid[p_all, w_all] = np.arange(n, dtype=np.int32)
            consensus_grid[p_all, w_all] = family_votes >= 3

        # Spatial coherence: pixel in consensus AND >= 3 distinct neighbors within 30m in consensus
        spatial_grid = np.zeros((p_count, 52), dtype=bool)
        for i, ns in enumerate(self._neighbors):
            if len(ns) >= 3:
                spatial_grid[i] = consensus_grid[i] & (consensus_grid[ns].sum(axis=0) >= 3)

        # Sustained priority: spatial coherence in current week AND preceding week (abstentions break chain)
        priority_grid = np.zeros((p_count, 52), dtype=bool)
        priority_grid[:, 1:] = spatial_grid[:, 1:] & spatial_grid[:, :-1]

        return YearInferenceResult(
            year=year,
            keys=keys,
            evaluable_grid=evaluable_grid,
            key_index_grid=key_index_grid,
            scores=scores,
            flags=flags,
            predictions=predictions,
            ndvi_observed=ndvi_observed,
            family_votes=family_votes,
            consensus_grid=consensus_grid,
            spatial_grid=spatial_grid,
            priority_grid=priority_grid,
        )

    def compute_metrics(
        self,
        year_results: dict[int, YearInferenceResult],
        from_year: int,
        from_week: int,
        to_year: int,
        to_week: int,
    ) -> list[MetricItem]:
        """
        Computes real evaluation metrics ONLY from actually evaluated predictions/observations:
        - MAE and RMSE for the 4 NDVI predictors per year & spatial split ('fit_region', 'heldout', 'all')
        - Alert rate per detector per year & split
        Never invents accuracy, precision, recall, or F1 without ground-truth labels.
        """
        metrics: list[MetricItem] = []
        splits = self.bundle.pixel_splits
        split_masks = {
            "fit_region": splits == "fit",
            "heldout": splits == "heldout",
            "all": np.ones(len(splits), dtype=bool),
        }

        for year, yr in sorted(year_results.items()):
            if len(yr.keys) == 0:
                continue
            p_arr = yr.keys[:, 0]
            w_arr = (yr.keys[:, 1] % 52) + 1

            # Filter strictly to requested [fromYear/fromWeek .. toYear/toWeek]
            in_period = np.ones(len(yr.keys), dtype=bool)
            if year == from_year:
                in_period &= w_arr >= from_week
            if year == to_year:
                in_period &= w_arr <= to_week

            period_label = (
                f"{year}-W{from_week:02d}..W{to_week:02d}"
                if from_year == to_year
                else f"{year}"
            )

            for split_name, pix_mask in split_masks.items():
                sel = in_period & pix_mask[p_arr]
                sample_count = int(sel.sum())
                if sample_count == 0:
                    continue

                obs = yr.ndvi_observed[sel].astype(np.float64)

                for pred_id in PREDICTOR_IDS:
                    pred = yr.predictions[pred_id][sel].astype(np.float64)
                    diff = pred - obs
                    mae = sanitize_float(float(np.mean(np.abs(diff))))
                    rmse = sanitize_float(float(np.sqrt(np.mean(diff * diff))))
                    metrics.append(
                        MetricItem(
                            metricName="mae",
                            modelId=pred_id,
                            period=period_label,
                            split=split_name,
                            value=mae,
                            sampleCount=sample_count,
                        )
                    )
                    metrics.append(
                        MetricItem(
                            metricName="rmse",
                            modelId=pred_id,
                            period=period_label,
                            split=split_name,
                            value=rmse,
                            sampleCount=sample_count,
                        )
                    )

                for det_id in DETECTOR_IDS:
                    alert_rate = sanitize_float(float(np.mean(yr.flags[det_id][sel])))
                    metrics.append(
                        MetricItem(
                            metricName="alert_rate",
                            modelId=det_id,
                            period=period_label,
                            split=split_name,
                            value=alert_rate,
                            sampleCount=sample_count,
                        )
                    )

        return metrics

    def iter_result_batches(
        self,
        grid: PreparedGrid,
        year_results: dict[int, YearInferenceResult],
        from_year: int,
        from_week: int,
        to_year: int,
        to_week: int,
        batch_size: int = 2500,
    ) -> Iterator[list[PixelWeekBatchItem]]:
        """
        Streams bounded batches of PixelWeekBatchItem covering the entire requested
        grid (both evaluable windows AND abstention records so the map distinguishes
        unevaluable pixels from evaluated pixels).
        """
        p_count = len(self.bundle.source_pixel_ids)
        thresholds = self.bundle.thresholds
        ref = self.bundle.reference
        batch: list[PixelWeekBatchItem] = []

        for year in range(from_year, to_year + 1):
            yr = year_results[year]
            w_start = from_week if year == from_year else 1
            w_end = to_week if year == to_year else 52

            for week in range(w_start, w_end + 1):
                w_idx = week - 1
                ws_str = week_start_date(year, week).isoformat()
                t_grid = (year - grid.start_year) * 52 + w_idx

                for p in range(p_count):
                    k_idx = int(yr.key_index_grid[p, w_idx])
                    lon = float(grid.longitudes[p])
                    lat = float(grid.latitudes[p])
                    pixel_uuid = grid.pixel_uuids[p]

                    if k_idx >= 0:
                        score_items = [
                            DetectorScoreItem(
                                modelId=d,
                                score=sanitize_float(float(yr.scores[d][k_idx])),
                                threshold=sanitize_float(thresholds[d]),
                                flagged=bool(yr.flags[d][k_idx]),
                            )
                            for d in DETECTOR_IDS
                        ]
                        obs_val = sanitize_float(float(yr.ndvi_observed[k_idx]))
                        pred_items = [
                            PredictorValueItem(
                                predictorId=pid,
                                ndviPredicted=sanitize_float(float(yr.predictions[pid][k_idx])),
                                ndviObserved=obs_val,
                            )
                            for pid in PREDICTOR_IDS
                        ]
                        consensus_votes = int(yr.family_votes[k_idx])
                        priority_val = PRIORITY_SUSTAINED if bool(yr.priority_grid[p, w_idx]) else None
                        batch.append(
                            PixelWeekBatchItem(
                                pixelId=pixel_uuid,
                                year=year,
                                week=week,
                                weekStart=ws_str,
                                longitude=lon,
                                latitude=lat,
                                evaluable=True,
                                abstentionReason=None,
                                consensus=consensus_votes,
                                priority=priority_val,
                                scores=score_items,
                                predictions=pred_items,
                            )
                        )
                    else:
                        reason = classify_abstention_reason(grid, ref, p, t_grid)
                        batch.append(
                            PixelWeekBatchItem(
                                pixelId=pixel_uuid,
                                year=year,
                                week=week,
                                weekStart=ws_str,
                                longitude=lon,
                                latitude=lat,
                                evaluable=False,
                                abstentionReason=reason,
                                consensus=None,
                                priority=None,
                                scores=[],
                                predictions=[],
                            )
                        )

                    if len(batch) >= batch_size:
                        yield batch
                        batch = []

        if batch:
            yield batch
