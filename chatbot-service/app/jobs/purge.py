from __future__ import annotations

import asyncio
import json
import logging
from datetime import timedelta

from app.core.chat_service import UtcClock
from app.core.ports import ChatRepository, ClockPort

log = logging.getLogger(__name__)


class ConversationPurgeWorker:
    """Purges conversations soft-deleted more than retention_days ago (Spec 9.5)."""

    def __init__(
        self,
        *,
        repo: ChatRepository,
        retention_days: int = 30,
        interval_minutes: int = 360,
        batch_size: int = 500,
        clock: ClockPort | None = None,
    ) -> None:
        self._repo = repo
        self._retention_days = retention_days
        self._interval_seconds = max(10, interval_minutes * 60)
        self._batch_size = batch_size
        self._clock = clock or UtcClock()
        self._task: asyncio.Task[None] | None = None

    async def run_once(self) -> int:
        cutoff = self._clock.now() - timedelta(days=self._retention_days)
        total_deleted = 0
        while True:
            deleted = await self._repo.purge_expired_conversations(
                cutoff=cutoff,
                batch_size=self._batch_size,
            )
            total_deleted += deleted
            if deleted < self._batch_size:
                break

        log.info(
            json.dumps(
                {
                    "event": "conversation_purge_cycle",
                    "deletedCount": total_deleted,
                    "retentionDays": self._retention_days,
                }
            )
        )
        return total_deleted

    def start(self) -> None:
        if self._task is None:
            self._task = asyncio.create_task(self._loop(), name="chatbot-purge-worker")

    async def stop(self) -> None:
        if self._task is not None:
            self._task.cancel()
            try:
                await self._task
            except asyncio.CancelledError:
                pass
            self._task = None

    async def _loop(self) -> None:
        while True:
            try:
                await asyncio.sleep(self._interval_seconds)
                await self.run_once()
            except asyncio.CancelledError:
                raise
            except Exception as exc:
                log.error(
                    json.dumps(
                        {
                            "event": "conversation_purge_error",
                            "errorType": type(exc).__name__,
                        }
                    )
                )
