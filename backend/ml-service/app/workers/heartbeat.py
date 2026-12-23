import logging
import threading
from typing import Optional

from app.clients.analysis_client import AnalysisClient, LeaseConflictError

logger = logging.getLogger(__name__)


class LeaseHeartbeatThread:
    """
    Dedicated background thread that renews the worker execution lease periodically
    so CPU-intensive inference never blocks lease heartbeats.
    """

    def __init__(
        self,
        analysis_client: AnalysisClient,
        run_id: str,
        attempt_id: str,
        lease_token: str,
        lease_seconds: int,
        interval_seconds: float,
    ) -> None:
        self._client = analysis_client
        self._run_id = run_id
        self._attempt_id = attempt_id
        self._lease_token = lease_token
        self._lease_seconds = lease_seconds
        self._interval = max(1.0, float(interval_seconds))
        self._stop_event = threading.Event()
        self._lease_lost = threading.Event()
        self._progress_lock = threading.Lock()
        self._progress: int = 1
        self._thread: Optional[threading.Thread] = None

    @property
    def lease_lost(self) -> bool:
        return self._lease_lost.is_set()

    def set_progress(self, progress: int) -> None:
        with self._progress_lock:
            self._progress = max(0, min(99, int(progress)))

    def start(self) -> None:
        self._thread = threading.Thread(
            target=self._loop,
            name=f"heartbeat-{self._run_id[:8]}",
            daemon=True,
        )
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None and self._thread.is_alive():
            self._thread.join(timeout=5.0)

    def _loop(self) -> None:
        while not self._stop_event.wait(self._interval):
            with self._progress_lock:
                prog = self._progress
            try:
                self._client.heartbeat(
                    run_id=self._run_id,
                    attempt_id=self._attempt_id,
                    lease_token=self._lease_token,
                    progress=prog,
                    lease_seconds=self._lease_seconds,
                )
                logger.debug("Heartbeat renewed for run=%s progress=%d%%", self._run_id, prog)
            except LeaseConflictError:
                logger.warning("Lease lost during heartbeat for run=%s attempt=%s", self._run_id, self._attempt_id)
                self._lease_lost.set()
                return
            except Exception as exc:
                logger.warning(
                    "Transient heartbeat failure for run=%s: %s",
                    self._run_id,
                    type(exc).__name__,
                )
