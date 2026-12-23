"""Tests for worker lease claiming, duplicate deliveries, non-blocking heartbeats, and failure handling."""

import json
import time
from types import SimpleNamespace

from app.clients.analysis_client import LeaseConflictError
from app.config import Settings
from app.workers.heartbeat import LeaseHeartbeatThread
from app.workers.processor import AnalysisJobProcessor, WorkerMetrics


class _FakeAnalysisClient:
    def __init__(self, claim_conflict: bool = False, heartbeat_conflict_after: int | None = None):
        self.claim_conflict = claim_conflict
        self.heartbeat_conflict_after = heartbeat_conflict_after
        self.heartbeats: list[dict] = []
        self.failures: list[dict] = []
        self.claims: int = 0

    def claim(self, run_id: str, worker_id: str, lease_seconds: int):
        self.claims += 1
        if self.claim_conflict:
            raise LeaseConflictError("Already claimed by another worker")
        return {
            "runId": run_id,
            "attemptId": "11111111-1111-4111-8111-111111111111",
            "attemptNumber": 1,
            "leaseToken": "22222222-2222-4222-8222-222222222222",
            "manifestChecksum": "a" * 64,
        }

    def heartbeat(self, run_id: str, attempt_id: str, lease_token: str, progress: int | None, lease_seconds: int):
        if self.heartbeat_conflict_after is not None and len(self.heartbeats) >= self.heartbeat_conflict_after:
            raise LeaseConflictError("Lease expired")
        self.heartbeats.append({"runId": run_id, "progress": progress})
        return {"runId": run_id, "attemptId": attempt_id, "progress": progress}

    def fail(self, run_id: str, payload):
        self.failures.append(payload.model_dump())
        return {"status": "FAILED"}


def test_duplicate_delivery_lease_conflict_is_skipped_cleanly():
    settings = Settings(OLIVE_ML_WORKER_ENABLED=False)
    fake_bundle = SimpleNamespace(
        model_version="V5",
        manifest_checksum="a" * 64,
        supported_area_id="00000000-0000-4000-8000-000000000001",
    )
    fake_analysis = _FakeAnalysisClient(claim_conflict=True)
    metrics = WorkerMetrics()

    processor = AnalysisJobProcessor(
        settings=settings,
        bundle=fake_bundle,
        engine=None,
        observation_client=None,
        analysis_client=fake_analysis,
        metrics=metrics,
    )

    envelope = {
        "eventId": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        "eventType": "analysis.requested.v1",
        "schemaVersion": "1.0",
        "occurredAt": "2026-12-22T15:00:00Z",
        "correlationId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
        "producer": "analysis-service",
        "payload": {
            "runId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
            "areaId": "00000000-0000-4000-8000-000000000001",
            "datasetVersion": "1fbe60a3-1301-45be-8da6-b7ada8743f0b",
            "modelVersion": "V5",
            "manifestChecksum": "a" * 64,
            "fromYear": 2024,
            "fromWeek": 6,
            "toYear": 2024,
            "toWeek": 52,
        },
    }
    processor.process_envelope(json.dumps(envelope))
    assert fake_analysis.claims == 1
    assert metrics.jobs_skipped_conflict == 1
    assert metrics.jobs_failed == 0


def test_incompatible_checksum_reports_non_retryable_failure():
    settings = Settings(OLIVE_ML_WORKER_ENABLED=False, OLIVE_ML_HEARTBEAT_INTERVAL_SECONDS=60)
    fake_bundle = SimpleNamespace(
        model_version="V5",
        manifest_checksum="b" * 64,  # differs from claim's "a" * 64
        supported_area_id="00000000-0000-4000-8000-000000000001",
    )
    fake_analysis = _FakeAnalysisClient(claim_conflict=False)
    metrics = WorkerMetrics()

    processor = AnalysisJobProcessor(
        settings=settings,
        bundle=fake_bundle,
        engine=None,
        observation_client=None,
        analysis_client=fake_analysis,
        metrics=metrics,
    )

    envelope = {
        "eventId": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        "eventType": "analysis.requested.v1",
        "schemaVersion": "1.0",
        "occurredAt": "2026-12-22T15:00:00Z",
        "correlationId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
        "producer": "analysis-service",
        "payload": {
            "runId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
            "areaId": "00000000-0000-4000-8000-000000000001",
            "datasetVersion": "1fbe60a3-1301-45be-8da6-b7ada8743f0b",
            "modelVersion": "V5",
            "manifestChecksum": "a" * 64,
            "fromYear": 2024,
            "fromWeek": 6,
            "toYear": 2024,
            "toWeek": 52,
        },
    }
    processor.process_envelope(json.dumps(envelope))
    assert metrics.jobs_failed == 1
    assert len(fake_analysis.failures) == 1
    assert fake_analysis.failures[0]["retryable"] is False
    assert fake_analysis.failures[0]["errorCode"] == "INCOMPATIBLE_INPUT"


def test_heartbeat_thread_renews_and_detects_lease_loss():
    fake_analysis = _FakeAnalysisClient(heartbeat_conflict_after=1)
    hb = LeaseHeartbeatThread(
        analysis_client=fake_analysis,
        run_id="run-1",
        attempt_id="att-1",
        lease_token="tok-1",
        lease_seconds=30,
        interval_seconds=1.0,
    )
    hb.set_progress(42)
    hb.start()
    try:
        deadline = time.monotonic() + 4.5
        while not hb.lease_lost and time.monotonic() < deadline:
            time.sleep(0.1)
    finally:
        hb.stop()

    assert len(fake_analysis.heartbeats) >= 1
    assert fake_analysis.heartbeats[0]["progress"] == 42
    assert hb.lease_lost is True
