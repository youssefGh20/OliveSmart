import datetime as dt
import logging
import time
from typing import Any, Callable, Iterator, Optional

import httpx

from app.clients.auth_client import ServiceTokenProvider

logger = logging.getLogger(__name__)


class ObservationClient:
    """
    HTTP client for Observation Service internal APIs (/internal/datasets/{id}/...).
    Streams paginated observations without buffering millions of dicts in RAM.
    """

    SCOPE = "dataset:read"

    def __init__(
        self,
        base_url: str,
        token_provider: ServiceTokenProvider,
        connect_timeout: float = 5.0,
        read_timeout: float = 90.0,
        max_retries: int = 3,
    ) -> None:
        self.base_url = base_url.rstrip("/")
        self.token_provider = token_provider
        self.max_retries = max(1, max_retries)
        self._timeout = httpx.Timeout(read_timeout, connect=connect_timeout)

    def get_dataset(self, dataset_id: str) -> dict[str, Any]:
        return self._get_json(f"/internal/datasets/{dataset_id}")

    def get_weather(
        self,
        dataset_id: str,
        from_date: Optional[dt.date] = None,
        to_date: Optional[dt.date] = None,
    ) -> dict[str, Any]:
        params: dict[str, str] = {}
        if from_date is not None:
            params["fromDate"] = from_date.isoformat()
        if to_date is not None:
            params["toDate"] = to_date.isoformat()
        return self._get_json(f"/internal/datasets/{dataset_id}/weather", params=params)

    def iter_observation_pages(
        self,
        dataset_id: str,
        from_year: int,
        to_year: int,
        limit: int = 5000,
        on_page: Optional[Callable[[int, int], None]] = None,
    ) -> Iterator[list[dict[str, Any]]]:
        """Yields observation pages sequentially using Observation Service keyset pagination."""
        cursor: Optional[dict[str, Any]] = None
        page_num = 0
        total_items = 0
        with httpx.Client(base_url=self.base_url, timeout=self._timeout) as client:
            while True:
                params: dict[str, Any] = {
                    "fromYear": from_year,
                    "toYear": to_year,
                    "limit": limit,
                }
                if cursor is not None:
                    params["cursorPixelId"] = cursor["pixelId"]
                    params["cursorYear"] = cursor["year"]
                    params["cursorWeek"] = cursor["week"]

                body = self._request_with_retry(
                    client, f"/internal/datasets/{dataset_id}/observations", params=params
                )
                items = body.get("items") or []
                page_num += 1
                total_items += len(items)
                if items:
                    yield items
                if on_page is not None:
                    on_page(page_num, total_items)

                cursor = body.get("nextCursor")
                if not cursor:
                    break

    def _get_json(self, path: str, params: Optional[dict[str, Any]] = None) -> dict[str, Any]:
        with httpx.Client(base_url=self.base_url, timeout=self._timeout) as client:
            return self._request_with_retry(client, path, params=params)

    def _request_with_retry(
        self,
        client: httpx.Client,
        path: str,
        params: Optional[dict[str, Any]] = None,
    ) -> dict[str, Any]:
        last_exc: Optional[Exception] = None
        for attempt in range(1, self.max_retries + 1):
            token = self.token_provider.get_token(self.SCOPE)
            try:
                resp = client.get(
                    path,
                    params=params,
                    headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
                )
                if resp.status_code == 401:
                    self.token_provider.evict(self.SCOPE)
                    if attempt < self.max_retries:
                        continue
                if resp.status_code in (400, 403, 404, 409):
                    resp.raise_for_status()
                resp.raise_for_status()
                return resp.json()
            except httpx.HTTPStatusError as exc:
                if exc.response.status_code in (400, 403, 404, 409):
                    raise
                last_exc = exc
            except Exception as exc:
                last_exc = exc
            logger.warning(
                "Observation Service GET %s failed (attempt %d/%d): %s",
                path,
                attempt,
                self.max_retries,
                type(last_exc).__name__,
            )
            if attempt < self.max_retries:
                time.sleep(0.5 * attempt)
        raise RuntimeError(f"Observation Service GET {path} failed") from last_exc
