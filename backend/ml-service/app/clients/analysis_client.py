import logging
import time
from typing import Any, Optional

import httpx

from app.clients.auth_client import ServiceTokenProvider
from app.schemas.contracts import CompleteRunPayload, FailRunPayload, SubmitBatchPayload

logger = logging.getLogger(__name__)


class LeaseConflictError(RuntimeError):
    """Raised when Analysis Service returns 409 Conflict (already claimed, stale lease, or terminal run)."""


class AnalysisClient:
    """
    HTTP client for Analysis Service internal worker protocol (/internal/runs/{id}/...).
    """

    SCOPE = "run:execute"

    def __init__(
        self,
        base_url: str,
        token_provider: ServiceTokenProvider,
        connect_timeout: float = 5.0,
        read_timeout: float = 120.0,
        max_retries: int = 3,
    ) -> None:
        self.base_url = base_url.rstrip("/")
        self.token_provider = token_provider
        self.max_retries = max(1, max_retries)
        self._timeout = httpx.Timeout(read_timeout, connect=connect_timeout)

    def claim(self, run_id: str, worker_id: str, lease_seconds: int) -> dict[str, Any]:
        return self._send_json(
            "POST",
            f"/internal/runs/{run_id}/claim",
            {"workerId": worker_id, "leaseSeconds": lease_seconds},
        )

    def heartbeat(
        self,
        run_id: str,
        attempt_id: str,
        lease_token: str,
        progress: Optional[int],
        lease_seconds: int,
    ) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "attemptId": attempt_id,
            "leaseToken": lease_token,
            "leaseSeconds": lease_seconds,
        }
        if progress is not None:
            payload["progress"] = max(0, min(100, int(progress)))
        return self._send_json("POST", f"/internal/runs/{run_id}/heartbeat", payload)

    def submit_batch(self, run_id: str, batch_id: str, payload: SubmitBatchPayload) -> dict[str, Any]:
        return self._send_json(
            "PUT",
            f"/internal/runs/{run_id}/batches/{batch_id}",
            payload.model_dump(mode="json"),
        )

    def complete(self, run_id: str, payload: CompleteRunPayload) -> dict[str, Any]:
        return self._send_json(
            "POST",
            f"/internal/runs/{run_id}/complete",
            payload.model_dump(mode="json"),
        )

    def fail(self, run_id: str, payload: FailRunPayload) -> dict[str, Any]:
        return self._send_json(
            "POST",
            f"/internal/runs/{run_id}/fail",
            payload.model_dump(mode="json"),
        )

    def _send_json(self, method: str, path: str, body: dict[str, Any]) -> dict[str, Any]:
        last_exc: Optional[Exception] = None
        for attempt in range(1, self.max_retries + 1):
            token = self.token_provider.get_token(self.SCOPE)
            try:
                with httpx.Client(base_url=self.base_url, timeout=self._timeout) as client:
                    resp = client.request(
                        method,
                        path,
                        json=body,
                        headers={
                            "Authorization": f"Bearer {token}",
                            "Content-Type": "application/json",
                            "Accept": "application/json",
                        },
                    )
                if resp.status_code == 401:
                    self.token_provider.evict(self.SCOPE)
                    if attempt < self.max_retries:
                        continue
                if resp.status_code == 409:
                    detail = resp.text[:300]
                    raise LeaseConflictError(f"409 Conflict on {method} {path}: {detail}")
                if resp.status_code in (400, 403, 404):
                    logger.error(
                        "Analysis Service %s %s rejected with HTTP %d: %s",
                        method,
                        path,
                        resp.status_code,
                        resp.text[:500],
                    )
                    resp.raise_for_status()
                resp.raise_for_status()
                return resp.json()
            except LeaseConflictError:
                raise
            except httpx.HTTPStatusError as exc:
                if exc.response.status_code in (400, 403, 404):
                    raise
                last_exc = exc
            except Exception as exc:
                last_exc = exc
            logger.warning(
                "Analysis Service %s %s failed (attempt %d/%d): %s",
                method,
                path,
                attempt,
                self.max_retries,
                type(last_exc).__name__,
            )
            if attempt < self.max_retries:
                time.sleep(0.5 * attempt)
        raise RuntimeError(f"Analysis Service {method} {path} failed") from last_exc
