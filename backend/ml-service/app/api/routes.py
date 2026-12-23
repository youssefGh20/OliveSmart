from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request, status

from app.models.bundle import V5ModelBundle
from app.schemas.contracts import ModelManifestDto
from app.security.jwt_auth import require_service_scope

router = APIRouter()


@router.get("/health")
def health(request: Request) -> dict[str, Any]:
    bundle: V5ModelBundle | None = getattr(request.app.state, "bundle", None)
    load_error: str | None = getattr(request.app.state, "load_error", None)
    if bundle is None:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=f"ML model bundle not ready: {load_error or 'not loaded'}",
        )
    consumer = getattr(request.app.state, "consumer", None)
    return {
        "status": "UP",
        "modelVersion": bundle.model_version,
        "manifestChecksum": bundle.manifest_checksum,
        "device": bundle.device,
        "pixels": len(bundle.source_pixel_ids),
        "workerEnabled": consumer is not None,
        "workerConnected": bool(consumer.is_connected) if consumer is not None else False,
    }


@router.get("/metrics")
def metrics(request: Request) -> dict[str, Any]:
    m = request.app.state.worker_metrics
    bundle: V5ModelBundle | None = getattr(request.app.state, "bundle", None)
    return {
        "modelVersion": bundle.model_version if bundle else None,
        "device": bundle.device if bundle else None,
        "jobsReceived": m.jobs_received,
        "jobsCompleted": m.jobs_completed,
        "jobsFailed": m.jobs_failed,
        "jobsSkippedConflict": m.jobs_skipped_conflict,
        "batchesSubmitted": m.batches_submitted,
        "recordsSubmitted": m.records_submitted,
        "lastRunId": m.last_run_id,
        "lastRunDurationSeconds": m.last_run_duration_seconds,
    }


@router.get(
    "/internal/models",
    response_model=list[ModelManifestDto],
    dependencies=[Depends(require_service_scope("model:read"))],
)
def list_models(request: Request) -> list[ModelManifestDto]:
    """
    Protected model registry endpoint for Analysis Service (aud=olivesmart-internal,
    token_kind=service, scope=model:read). Exposes immutable metadata only, never weights.
    """
    bundle: V5ModelBundle | None = getattr(request.app.state, "bundle", None)
    if bundle is None:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Model bundle is not loaded",
        )
    return [bundle.manifest_dto]
