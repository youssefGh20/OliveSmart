"""
End-to-end execution of a single analysis.requested.v1 event:
1. Validate envelope & payload against loaded V5 bundle
2. Claim exclusive execution lease (POST /internal/runs/{id}/claim)
3. Start non-blocking LeaseHeartbeatThread
4. Stream observations & weather from Observation Service (no direct DB access)
5. Build aligned grid, rolling ERA5 weather, execute all 7 detectors + 4 predictors + spatial priority
6. Stream checksummed result batches (PUT /internal/runs/{id}/batches/{batchId})
7. Submit exact batch count, record count, and real MAE/RMSE/alert_rate metrics (POST /complete)
8. On error, call POST /internal/runs/{id}/fail (retryable vs non-retryable)
"""

import datetime as dt
import logging
import time
from dataclasses import dataclass, field
from typing import Any

from app.clients.analysis_client import AnalysisClient, LeaseConflictError
from app.clients.observation_client import ObservationClient
from app.config import Settings
from app.inference.checksum import compute_batch_checksum
from app.inference.engine import V5InferenceEngine
from app.models.bundle import V5ModelBundle
from app.preprocessing.grid import GridCompatibilityError, build_aligned_grid
from app.preprocessing.weather import build_weekly_weather_matrix
from app.schemas.contracts import (
    AnalysisRequestedPayload,
    CompleteRunPayload,
    EventEnvelopeDto,
    FailRunPayload,
    SubmitBatchPayload,
)
from app.workers.heartbeat import LeaseHeartbeatThread

logger = logging.getLogger(__name__)


@dataclass
class WorkerMetrics:
    jobs_received: int = 0
    jobs_completed: int = 0
    jobs_failed: int = 0
    jobs_skipped_conflict: int = 0
    batches_submitted: int = 0
    records_submitted: int = 0
    last_run_id: str | None = None
    last_run_duration_seconds: float | None = None
    extra: dict[str, Any] = field(default_factory=dict)


class AnalysisJobProcessor:
    def __init__(
        self,
        settings: Settings,
        bundle: V5ModelBundle,
        engine: V5InferenceEngine,
        observation_client: ObservationClient,
        analysis_client: AnalysisClient,
        metrics: WorkerMetrics,
    ) -> None:
        self.settings = settings
        self.bundle = bundle
        self.engine = engine
        self.observation_client = observation_client
        self.analysis_client = analysis_client
        self.metrics = metrics

    def process_envelope(self, raw_body: bytes | str) -> None:
        """
        Processes one RabbitMQ analysis.requested.v1 message.
        Returns normally when the job outcome is durably handled (completed, failed, or skipped conflict)
        so the consumer can ACK the message cleanly.
        Raises on transient infrastructure failure before claiming so the consumer can retry/DLQ.
        """
        self.metrics.jobs_received += 1
        text = raw_body.decode("utf-8") if isinstance(raw_body, (bytes, bytearray)) else raw_body
        envelope = EventEnvelopeDto.model_validate_json(text)
        if envelope.eventType != "analysis.requested.v1":
            raise ValueError(f"Unexpected eventType: {envelope.eventType}")

        req = AnalysisRequestedPayload.model_validate(envelope.payload)
        logger.info(
            "Received analysis.requested.v1 eventId=%s runId=%s dataset=%s model=%s period=%d-W%02d..%d-W%02d",
            envelope.eventId,
            req.runId,
            req.datasetVersion,
            req.modelVersion,
            req.fromYear,
            req.fromWeek,
            req.toYear,
            req.toWeek,
        )

        # Claim exclusive execution lease before doing any heavy work
        try:
            claim = self.analysis_client.claim(
                run_id=req.runId,
                worker_id=self.settings.worker_id,
                lease_seconds=self.settings.lease_seconds,
            )
        except LeaseConflictError as exc:
            # Already claimed by another worker or already terminal (duplicate delivery) -> ACK cleanly
            logger.info("Skipping run %s due to lease conflict / terminal state: %s", req.runId, exc)
            self.metrics.jobs_skipped_conflict += 1
            return

        attempt_id = str(claim["attemptId"])
        lease_token = str(claim["leaseToken"])
        run_id = str(claim["runId"])
        started_ts = time.perf_counter()

        heartbeat = LeaseHeartbeatThread(
            analysis_client=self.analysis_client,
            run_id=run_id,
            attempt_id=attempt_id,
            lease_token=lease_token,
            lease_seconds=self.settings.lease_seconds,
            interval_seconds=self.settings.heartbeat_interval_seconds,
        )
        heartbeat.start()

        try:
            self._validate_request_against_bundle(req, claim)
            heartbeat.set_progress(5)

            # 1. Verify dataset metadata via Observation Service
            dataset = self.observation_client.get_dataset(req.datasetVersion)
            if str(dataset.get("status", "")).upper() != "READY":
                raise GridCompatibilityError(f"Dataset {req.datasetVersion} is not READY")
            if str(dataset.get("areaId")) != req.areaId:
                raise GridCompatibilityError("Dataset areaId mismatch with analysis request")
            weather_meta = dataset.get("weather") or {}
            if not weather_meta.get("available"):
                raise GridCompatibilityError("V5 requires weather data, which is unavailable in dataset")

            # 2. Fetch daily weather with >= 90-day lookback before Jan 1 of fromYear
            weather_from = dt.date(req.fromYear - 1, 9, 1)
            weather_to = dt.date(req.toYear, 12, 31)
            weather_resp = self.observation_client.get_weather(
                req.datasetVersion, from_date=weather_from, to_date=weather_to
            )
            years = list(range(req.fromYear, req.toYear + 1))
            weather_week = build_weekly_weather_matrix(weather_resp.get("items") or [], years)
            heartbeat.set_progress(10)

            # 3. Stream paginated observations for full calendar years [fromYear..toYear]
            # (full years are required for 6-week same-year lag windows and week-1 spatial priority context)
            expected_obs_approx = max(1, len(self.bundle.source_pixel_ids) * 52 * len(years))

            def _on_obs_page(page_num: int, total_items: int) -> None:
                if heartbeat.lease_lost:
                    raise LeaseConflictError("Execution lease lost while fetching observations")
                frac = min(1.0, total_items / expected_obs_approx)
                heartbeat.set_progress(10 + int(frac * 20))

            obs_pages = self.observation_client.iter_observation_pages(
                dataset_id=req.datasetVersion,
                from_year=req.fromYear,
                to_year=req.toYear,
                limit=self.settings.obs_page_limit,
                on_page=_on_obs_page,
            )
            grid = build_aligned_grid(self.bundle, years, obs_pages, req.areaId)
            heartbeat.set_progress(32)

            # 4. Run exact V5 inference across all requested calendar years
            year_results = {}
            for idx_y, y in enumerate(years):
                if heartbeat.lease_lost:
                    raise LeaseConflictError("Execution lease lost prior to inference")

                def _on_inf_chunk(chunk_frac: float, _idx: int = idx_y) -> None:
                    if heartbeat.lease_lost:
                        raise LeaseConflictError("Execution lease lost during inference")
                    overall = (_idx + chunk_frac) / len(years)
                    heartbeat.set_progress(32 + int(overall * 33))

                year_results[y] = self.engine.run_year(grid, weather_week, y, on_chunk_progress=_on_inf_chunk)

            heartbeat.set_progress(66)

            # 5. Compute real prediction & detector summary metrics
            run_metrics = self.engine.compute_metrics(
                year_results, req.fromYear, req.fromWeek, req.toYear, req.toWeek
            )

            # 6. Stream checksummed result batches to Analysis Service
            total_nominal_weeks = sum(
                (req.toWeek if y == req.toYear else 52) - (req.fromWeek if y == req.fromYear else 1) + 1
                for y in years
            )
            total_expected_records = len(self.bundle.source_pixel_ids) * total_nominal_weeks

            batch_count = 0
            record_count = 0
            for batch_items in self.engine.iter_result_batches(
                grid,
                year_results,
                req.fromYear,
                req.fromWeek,
                req.toYear,
                req.toWeek,
                batch_size=self.settings.result_batch_size,
            ):
                if heartbeat.lease_lost:
                    raise LeaseConflictError("Execution lease lost during batch upload")

                batch_count += 1
                record_count += len(batch_items)
                batch_id = f"batch-{batch_count:06d}"
                checksum = compute_batch_checksum(batch_items)
                upload_prog = 66 + int(min(1.0, record_count / max(1, total_expected_records)) * 32)
                heartbeat.set_progress(upload_prog)

                self.analysis_client.submit_batch(
                    run_id=run_id,
                    batch_id=batch_id,
                    payload=SubmitBatchPayload(
                        attemptId=attempt_id,
                        leaseToken=lease_token,
                        checksum=checksum,
                        progress=upload_prog,
                        records=batch_items,
                    ),
                )
                self.metrics.batches_submitted += 1
                self.metrics.records_submitted += len(batch_items)

            # 7. Complete run with exact verified batch & record counts + metrics
            self.analysis_client.complete(
                run_id=run_id,
                payload=CompleteRunPayload(
                    attemptId=attempt_id,
                    leaseToken=lease_token,
                    expectedBatchCount=batch_count,
                    expectedRecordCount=record_count,
                    metrics=run_metrics,
                ),
            )
            elapsed = time.perf_counter() - started_ts
            self.metrics.jobs_completed += 1
            self.metrics.last_run_id = run_id
            self.metrics.last_run_duration_seconds = round(elapsed, 2)
            logger.info(
                "Completed V5 run=%s attempt=%s batches=%d records=%d metrics=%d in %.2fs",
                run_id,
                attempt_id,
                batch_count,
                record_count,
                len(run_metrics),
                elapsed,
            )

        except LeaseConflictError as exc:
            # Stale lease or run taken over by another worker -> do not fail someone else's attempt
            logger.warning("Aborting stale worker execution for run=%s: %s", run_id, exc)
            self.metrics.jobs_skipped_conflict += 1
        except (GridCompatibilityError, ValueError) as exc:
            logger.error("Non-retryable validation/compatibility failure on run=%s: %s", run_id, exc)
            self._safe_report_failure(run_id, attempt_id, lease_token, "INCOMPATIBLE_INPUT", str(exc), retryable=False)
            self.metrics.jobs_failed += 1
        except Exception as exc:
            logger.exception("Retryable execution failure on run=%s", run_id)
            self._safe_report_failure(
                run_id,
                attempt_id,
                lease_token,
                "ML_WORKER_ERROR",
                f"{type(exc).__name__}: {exc}"[:950],
                retryable=True,
            )
            self.metrics.jobs_failed += 1
        finally:
            heartbeat.stop()

    def _validate_request_against_bundle(self, req: AnalysisRequestedPayload, claim: dict[str, Any]) -> None:
        if req.modelVersion != self.bundle.model_version:
            raise GridCompatibilityError(
                f"Requested modelVersion '{req.modelVersion}' does not match loaded '{self.bundle.model_version}'"
            )
        expected_cs = str(claim.get("manifestChecksum") or req.manifestChecksum).lower()
        if expected_cs != self.bundle.manifest_checksum:
            raise GridCompatibilityError(
                f"Manifest checksum mismatch: run pinned '{expected_cs}', loaded '{self.bundle.manifest_checksum}'"
            )
        if req.areaId != self.bundle.supported_area_id:
            raise GridCompatibilityError(
                f"Study area '{req.areaId}' is not supported by V5 Meknes bundle"
            )
        if not (1 <= req.fromWeek <= 52 and 1 <= req.toWeek <= 52):
            raise GridCompatibilityError("Invalid week range (must be 1..52)")
        if (req.fromYear * 100 + req.fromWeek) > (req.toYear * 100 + req.toWeek):
            raise GridCompatibilityError("Start period must be <= end period")

    def _safe_report_failure(
        self,
        run_id: str,
        attempt_id: str,
        lease_token: str,
        error_code: str,
        error_message: str,
        retryable: bool,
    ) -> None:
        try:
            self.analysis_client.fail(
                run_id=run_id,
                payload=FailRunPayload(
                    attemptId=attempt_id,
                    leaseToken=lease_token,
                    errorCode=error_code,
                    errorMessage=error_message[:950],
                    retryable=retryable,
                ),
            )
        except Exception as report_exc:
            logger.warning("Failed to report run failure for %s: %s", run_id, report_exc)
