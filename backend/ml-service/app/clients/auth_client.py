import logging
import threading
import time
from typing import Optional

import httpx

logger = logging.getLogger(__name__)


class ServiceTokenProvider:
    """
    Obtains and caches short-lived OAuth2 client_credentials tokens from Auth Service.
    Thread-safe so the heartbeat thread and inference worker share tokens safely.
    """

    def __init__(
        self,
        auth_issuer: str,
        client_id: str,
        client_secret: str,
        connect_timeout: float = 5.0,
        read_timeout: float = 15.0,
        max_retries: int = 3,
    ) -> None:
        self.token_url = f"{auth_issuer.rstrip('/')}/oauth2/token"
        self.client_id = client_id
        self.client_secret = client_secret
        self.max_retries = max(1, max_retries)
        self._timeout = httpx.Timeout(read_timeout, connect=connect_timeout)
        self._lock = threading.Lock()
        self._cache: dict[str, tuple[str, float]] = {}

    def get_token(self, scope: str) -> str:
        now = time.monotonic()
        with self._lock:
            cached = self._cache.get(scope)
            if cached is not None and cached[1] > now + 15.0:
                return cached[0]

        token, expires_in = self._fetch_token(scope)
        with self._lock:
            self._cache[scope] = (token, time.monotonic() + expires_in)
        return token

    def evict(self, scope: Optional[str] = None) -> None:
        with self._lock:
            if scope is None:
                self._cache.clear()
            else:
                self._cache.pop(scope, None)

    def _fetch_token(self, scope: str) -> tuple[str, float]:
        if not self.client_secret:
            raise RuntimeError("OLIVE_AUTH_ML_CLIENT_SECRET is not configured")

        last_exc: Optional[Exception] = None
        for attempt in range(1, self.max_retries + 1):
            try:
                with httpx.Client(timeout=self._timeout) as client:
                    resp = client.post(
                        self.token_url,
                        auth=(self.client_id, self.client_secret),
                        data={"grant_type": "client_credentials", "scope": scope},
                        headers={"Accept": "application/json"},
                    )
                    resp.raise_for_status()
                    body = resp.json()
                    access_token = body["access_token"]
                    expires_in = float(body.get("expires_in", 300))
                    return access_token, expires_in
            except Exception as exc:
                last_exc = exc
                logger.warning(
                    "Auth token request failed (attempt %d/%d): %s",
                    attempt,
                    self.max_retries,
                    type(exc).__name__,
                )
                if attempt < self.max_retries:
                    time.sleep(0.5 * attempt)
        raise RuntimeError(f"Unable to acquire service token from {self.token_url}") from last_exc
