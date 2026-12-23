"""
Standalone scientific parity verification script for OliveSmart V5.
Fetches real 2024 observations and ERA5 weather from Observation Service (or reads
from a local JSON/CSV export) and compares freshly inferred V5 outputs against the
original historical V5 reference exports in artifacts/v5:
  - pixel_scores_2024.csv.gz
  - spatial_weekly_summary.csv
  - comparison.csv
  - xgb_regression_metrics.csv
  - weather_weekly.csv

Never uses exported scores as an inference shortcut — computes everything from scratch.
"""

import argparse
import datetime as dt
import json
import os
import sys
import time
from pathlib import Path

import numpy as np
import pandas as pd

# Allow running directly as a script from repo root or ml-service dir
SERVICE_DIR = Path(__file__).resolve().parent.parent
if str(SERVICE_DIR) not in sys.path:
    sys.path.insert(0, str(SERVICE_DIR))

from app.clients.auth_client import ServiceTokenProvider
from app.clients.observation_client import ObservationClient
from app.config import Settings
from app.inference.engine import V5InferenceEngine
from app.models.bundle import DETECTOR_IDS, NOTEBOOK_TO_DETECTOR_ID, PREDICTOR_IDS, load_v5_bundle
from app.preprocessing.grid import build_aligned_grid
from app.preprocessing.weather import build_weekly_weather_matrix

DETECTOR_TO_NOTEBOOK = {v: k for k, v in NOTEBOOK_TO_DETECTOR_ID.items()}
PREDICTOR_TO_NOTEBOOK = {
    "seasonal_median": "Médiane saisonnière",
    "persistence": "Persistance",
    "xgboost_no_weather": "XGBoost sans météo",
    "xgboost_with_weather": "XGBoost + météo",
}


def main() -> None:
    parser = argparse.ArgumentParser(description="Verify OliveSmart V5 inference parity against original exports")
    parser.add_argument("--dataset-id", default="1fbe60a3-1301-45be-8da6-b7ada8743f0b")
    parser.add_argument("--area-id", default="00000000-0000-4000-8000-000000000001")
    parser.add_argument("--report-out", default="")
    args = parser.parse_args()

    t0 = time.perf_counter()
    settings = Settings()
    bundle = load_v5_bundle(
        artifacts_dir=settings.artifacts_dir,
        hash_manifest_path=settings.artifact_hash_manifest,
        verify_hashes=True,
        requested_device=settings.device,
        torch_num_threads=settings.torch_num_threads,
    )
    engine = V5InferenceEngine(bundle, chunk_size=settings.inference_chunk_size)

    token_provider = ServiceTokenProvider(
        auth_issuer=settings.auth_issuer,
        client_id=settings.client_id,
        client_secret=settings.client_secret,
    )
    obs_client = ObservationClient(settings.observation_base_url, token_provider)

    t_fetch_start = time.perf_counter()
    weather_resp = obs_client.get_weather(
        args.dataset_id, from_date=dt.date(2019, 9, 1), to_date=dt.date(2024, 12, 31)
    )
    weather_week_all = build_weekly_weather_matrix(weather_resp["items"], years=[2020, 2021, 2022, 2023, 2024])
    weather_week_2024 = weather_week_all[208:260]  # 2024 slice

    pages = obs_client.iter_observation_pages(args.dataset_id, from_year=2024, to_year=2024, limit=5000)
    grid = build_aligned_grid(bundle, [2024], pages, args.area_id)
    t_fetch = time.perf_counter() - t_fetch_start

    t_inf_start = time.perf_counter()
    yr = engine.run_year(grid, weather_week_2024, year=2024)
    t_inf = time.perf_counter() - t_inf_start

    # 1. Weather parity vs weather_weekly.csv (all 260 weeks x 24 features)
    ref_weather = pd.read_csv(settings.artifacts_dir / "weather_weekly.csv").iloc[:, 3:].to_numpy(dtype=np.float32)
    weather_max_diff = float(np.max(np.abs(weather_week_all - ref_weather)))

    # 2. Aggregate counts for 2024 weeks 6..52 and Week 16
    w6_52_nominal = len(bundle.source_pixel_ids) * 47
    w6_52_evaluable = int(yr.evaluable_grid[:, 5:].sum())
    w6_52_abstentions = w6_52_nominal - w6_52_evaluable
    w6_52_consensus = int(yr.consensus_grid[:, 5:].sum())
    w6_52_priority = int(yr.priority_grid[:, 5:].sum())

    w16_idx = 15
    w16_evaluable = int(yr.evaluable_grid[:, w16_idx].sum())
    w16_abstentions = len(bundle.source_pixel_ids) - w16_evaluable
    w16_consensus = int(yr.consensus_grid[:, w16_idx].sum())
    w16_priority = int(yr.priority_grid[:, w16_idx].sum())

    # 3. Compare weekly summary vs spatial_weekly_summary.csv
    ref_spatial = pd.read_csv(settings.artifacts_dir / "spatial_weekly_summary.csv")
    weekly_mismatches = 0
    for _, row in ref_spatial.iterrows():
        wi = int(row["week"]) - 1
        if (
            int(yr.evaluable_grid[:, wi].sum()) != int(row["scored"])
            or int(yr.consensus_grid[:, wi].sum()) != int(row["consensus"])
            or int(yr.priority_grid[:, wi].sum()) != int(row["priority"])
        ):
            weekly_mismatches += 1

    # 4. Per-pixel-week comparison against pixel_scores_2024.csv.gz
    ref_scores = pd.read_csv(settings.artifacts_dir / "pixel_scores_2024.csv.gz")
    ref_p = pd.Index(bundle.source_pixel_ids).get_indexer(ref_scores["pixel_id"])
    ref_w = ref_scores["week"].to_numpy(dtype=np.int32) - 1
    k_indices = yr.key_index_grid[ref_p, ref_w]
    aligned_all_found = bool((k_indices >= 0).all()) and len(ref_scores) == len(yr.keys)

    score_diffs = {}
    flag_mismatches = {}
    for det_id in DETECTOR_IDS:
        nb_name = DETECTOR_TO_NOTEBOOK[det_id]
        ref_s = ref_scores[f"score_{nb_name}"].to_numpy(dtype=np.float64)
        new_s = yr.scores[det_id][k_indices].astype(np.float64)
        diff = np.abs(new_s - ref_s)
        score_diffs[det_id] = {
            "max_abs_diff": float(np.max(diff)),
            "p99_abs_diff": float(np.percentile(diff, 99)),
            "mean_abs_diff": float(np.mean(diff)),
        }
        ref_f = ref_scores[f"alert_{nb_name}"].to_numpy(dtype=bool)
        new_f = yr.flags[det_id][k_indices]
        flag_mismatches[det_id] = int(np.sum(ref_f != new_f))

    family_vote_mismatches = int(
        np.sum(yr.family_votes[k_indices] != ref_scores["family_votes"].to_numpy(dtype=np.int16))
    )
    priority_mismatches = int(
        np.sum(yr.priority_grid[ref_p, ref_w] != ref_scores["priority"].to_numpy(dtype=bool))
    )

    # 5. Compare predictor MAE/RMSE against xgb_regression_metrics.csv (2024 rows)
    ref_reg = pd.read_csv(settings.artifacts_dir / "xgb_regression_metrics.csv")
    ref_reg_2024 = ref_reg[ref_reg["year"] == 2024]
    computed_metrics = engine.compute_metrics({2024: yr}, 2024, 6, 2024, 52)
    metric_map = {(m.split, m.modelId, m.metricName): m.value for m in computed_metrics}
    reg_diffs = {}
    for _, row in ref_reg_2024.iterrows():
        split = row["split"]
        nb_model = row["model"]
        pred_id = [k for k, v in PREDICTOR_TO_NOTEBOOK.items() if v == nb_model][0]
        mae_diff = abs(metric_map[(split, pred_id, "mae")] - float(row["MAE"]))
        rmse_diff = abs(metric_map[(split, pred_id, "rmse")] - float(row["RMSE"]))
        reg_diffs[f"{split}:{pred_id}"] = {
            "mae_computed": metric_map[(split, pred_id, "mae")],
            "mae_ref": float(row["MAE"]),
            "mae_abs_diff": mae_diff,
            "rmse_computed": metric_map[(split, pred_id, "rmse")],
            "rmse_ref": float(row["RMSE"]),
            "rmse_abs_diff": rmse_diff,
        }

    report = {
        "datasetVersion": args.dataset_id,
        "manifestChecksum": bundle.manifest_checksum,
        "timingsSeconds": {
            "fetchAndAlign": round(t_fetch, 2),
            "inferenceAndSpatial": round(t_inf, 2),
            "total": round(time.perf_counter() - t0, 2),
        },
        "weatherMaxAbsDiff": weather_max_diff,
        "weeks6to52": {
            "nominal": w6_52_nominal,
            "evaluable": w6_52_evaluable,
            "abstentions": w6_52_abstentions,
            "consensus": w6_52_consensus,
            "sustainedPriority": w6_52_priority,
        },
        "week16": {
            "date": "2024-04-15",
            "pixels": len(bundle.source_pixel_ids),
            "evaluable": w16_evaluable,
            "abstentions": w16_abstentions,
            "consensus": w16_consensus,
            "sustainedPriority": w16_priority,
            "priorityAreaHa": round(w16_priority * 0.04, 2),
        },
        "spatialWeeklySummaryMismatches": weekly_mismatches,
        "alignedAllReferenceRows": aligned_all_found,
        "scoreDiffs": score_diffs,
        "flagMismatches": flag_mismatches,
        "familyVoteMismatches": family_vote_mismatches,
        "priorityMismatches": priority_mismatches,
        "regressionMetricDiffs": reg_diffs,
    }

    text = json.dumps(report, indent=2)
    print(text)
    if args.report_out:
        Path(args.report_out).write_text(text, encoding="utf-8")


if __name__ == "__main__":
    main()
