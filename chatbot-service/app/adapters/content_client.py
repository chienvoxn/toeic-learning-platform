from __future__ import annotations

from uuid import UUID

import httpx

from app.core.models import QuizSummary
from app.core.ports import CatalogOutcome


class HttpContentCatalogClient:
    """Calls GET /ms/v1/contents/quizzes using actor's Bearer token (Spec 4)."""

    TIMEOUT_SECONDS = 3.0

    def __init__(
        self,
        base_url: str,
        client: httpx.AsyncClient | None = None,
    ) -> None:
        self._base_url = base_url.rstrip("/")
        self._external_client = client

    async def list_published(self, bearer_token: str) -> CatalogOutcome:
        url = f"{self._base_url}/ms/v1/contents/quizzes"
        headers = {
            "Accept": "application/json",
            "Authorization": f"Bearer {bearer_token}",
        }

        for attempt in range(2):
            try:
                if self._external_client is not None:
                    resp = await self._external_client.get(
                        url,
                        headers=headers,
                        timeout=self.TIMEOUT_SECONDS,
                    )
                else:
                    async with httpx.AsyncClient(timeout=self.TIMEOUT_SECONDS) as client:
                        resp = await client.get(url, headers=headers)
                break
            except httpx.TransportError:
                if attempt == 0:
                    continue
                return CatalogOutcome(unavailable=True)
            except Exception:
                return CatalogOutcome(unavailable=True)

        if resp.status_code != 200:
            return CatalogOutcome(unavailable=True)

        try:
            raw_list = resp.json()
            if not isinstance(raw_list, list):
                return CatalogOutcome(unavailable=True)
            quizzes = [
                QuizSummary(
                    quiz_id=UUID(str(item["id"])),
                    title=str(item["title"]),
                    part=int(item["part"]),
                    premium=bool(item.get("premium", False)),
                    question_count=int(item.get("count", 0)),
                )
                for item in raw_list
                if isinstance(item, dict) and "id" in item and "part" in item
            ]
            return CatalogOutcome(quizzes=quizzes)
        except Exception:
            return CatalogOutcome(unavailable=True)
