from __future__ import annotations

import math
import re
import time
from collections import deque
from collections.abc import Callable
from uuid import UUID

from app.core.models import (
    InvalidParameterError,
    MessageRecord,
    RateLimitedError,
    SourceRef,
    WarningCode,
)

MAX_MESSAGE_LENGTH = 1000
MAX_TITLE_LENGTH = 120
MAX_ANSWER_LENGTH = 2000
MAX_HISTORY_TOKEN_BUDGET = 2000

LOOKUP_WORD_RE = re.compile(r"^[a-z]+(?:['-][a-z]+)*$")
_EDGE_PUNCT_RE = re.compile(r"^[^A-Za-z0-9]+|[^A-Za-z0-9]+$")

# Detects A/B/C/D multiple-choice questions pasted for answer solving
_CHOICE_ABCD_RE = re.compile(
    r"(?:^|\s|\()A[\)\.\:\-]\s+\S+.*?(?:\s|\()B[\)\.\:\-]\s+\S+.*?(?:\s|\()C[\)\.\:\-]\s+\S+.*?(?:\s|\()D[\)\.\:\-]\s+\S+",
    re.IGNORECASE | re.DOTALL,
)
_ASK_ANSWER_KEY_RE = re.compile(
    r"(?:đáp\s*án\s*(?:đúng\s*)?(?:câu\s*này\s*)?là\s*(?:gì|câu\s*nào|a|b|c|d)|"
    r"chọn\s*(?:đáp\s*án\s*)?(?:a|b|c|d)\s*(?:hay|hoặc|,)|"
    r"which\s+(?:option|choice|answer)\s+is\s+correct|"
    r"what\s+is\s+the\s+correct\s+(?:answer|choice))",
    re.IGNORECASE,
)


def validate_user_message(raw: str) -> str:
    if not isinstance(raw, str):
        raise InvalidParameterError("message must be a string")
    for ch in raw:
        code = ord(ch)
        if (code < 32 and ch not in ("\n", "\r", "\t")) or code == 127:
            raise InvalidParameterError("message contains disallowed control characters")
    trimmed = raw.strip()
    if not trimmed:
        raise InvalidParameterError("message must not be empty")
    if len(trimmed) > MAX_MESSAGE_LENGTH:
        raise InvalidParameterError(
            f"message exceeds maximum length of {MAX_MESSAGE_LENGTH} characters"
        )
    return trimmed


def validate_conversation_title(raw: str | None) -> str:
    if raw is None:
        return ""
    for ch in raw:
        code = ord(ch)
        if code < 32 or code == 127:
            raise InvalidParameterError("title contains disallowed control characters")
    trimmed = raw.strip()
    if len(trimmed) > MAX_TITLE_LENGTH:
        raise InvalidParameterError(
            f"title exceeds maximum length of {MAX_TITLE_LENGTH} characters"
        )
    return trimmed


def normalize_lookup_word(raw_word: str | None) -> str | None:
    if not raw_word:
        return None
    cleaned = raw_word.strip().replace("’", "'").replace("–", "-").replace("—", "-")
    cleaned = _EDGE_PUNCT_RE.sub("", cleaned).lower()
    if not cleaned or len(cleaned) > 120:
        return None
    if not LOOKUP_WORD_RE.match(cleaned):
        return None
    return cleaned


def looks_like_exam_solving(message: str) -> bool:
    if _CHOICE_ABCD_RE.search(message):
        return True
    if "____" in message or "___" in message:
        if re.search(r"\([A-D]\)|\b[A-D]\.", message):
            return True
    if _ASK_ANSWER_KEY_RE.search(message) and (
        "____" in message or re.search(r"\b[A-D][\)\.]", message) or len(message.split()) >= 12
    ):
        return True
    return False


def trim_history_to_budget(
    messages: list[MessageRecord],
    max_messages: int = 6,
    max_tokens: int = MAX_HISTORY_TOKEN_BUDGET,
) -> list[MessageRecord]:
    recent = messages[-max_messages:]
    selected_reversed: list[MessageRecord] = []
    used_tokens = 0
    for msg in reversed(recent):
        # Conservative token approximation (~3.5 chars/token for Vietnamese+English)
        est_tokens = max(1, len(msg.content) // 3)
        if selected_reversed and used_tokens + est_tokens > max_tokens:
            break
        selected_reversed.append(msg)
        used_tokens += est_tokens
    selected_reversed.reverse()
    return selected_reversed


def validate_output_and_citations(
    raw_answer: str,
    candidate_sources: list[SourceRef],
    allowed_evidence_ids: set[str],
) -> tuple[str, tuple[SourceRef, ...], list[WarningCode]]:
    warnings: list[WarningCode] = []
    valid_sources: list[SourceRef] = []
    seen_keys: set[tuple[str, str]] = set()
    removed_any = False

    for src in candidate_sources:
        if src.ref_id not in allowed_evidence_ids:
            removed_any = True
            continue
        key = (src.type.value, src.ref_id)
        if key not in seen_keys:
            seen_keys.add(key)
            valid_sources.append(src)

    if removed_any:
        warnings.append(WarningCode.CITATION_REMOVED)

    clean_answer = raw_answer.strip()
    if len(clean_answer) > MAX_ANSWER_LENGTH:
        clean_answer = clean_answer[: MAX_ANSWER_LENGTH - 3].rstrip() + "..."

    return clean_answer, tuple(valid_sources), warnings


class ActorRateLimiter:
    """In-memory sliding-window rate & concurrency limiter per actor (Spec 9.2)."""

    WINDOW_SECONDS = 60.0

    def __init__(
        self,
        *,
        max_concurrent: int = 2,
        llm_per_minute: int = 10,
        vocab_per_minute: int = 30,
        clock_fn: Callable[[], float] | None = None,
    ) -> None:
        self._max_concurrent = max_concurrent
        self._llm_per_minute = llm_per_minute
        self._vocab_per_minute = vocab_per_minute
        self._clock = clock_fn or time.monotonic

        self._in_flight: dict[UUID, int] = {}
        self._llm_timestamps: dict[UUID, deque[float]] = {}
        self._vocab_timestamps: dict[UUID, deque[float]] = {}

    def acquire_concurrency(self, user_id: UUID) -> None:
        current = self._in_flight.get(user_id, 0)
        if current >= self._max_concurrent:
            raise RateLimitedError(
                retry_after_seconds=2,
                message="Too many concurrent chat requests",
            )
        self._in_flight[user_id] = current + 1

    def release_concurrency(self, user_id: UUID) -> None:
        current = self._in_flight.get(user_id, 0)
        if current <= 1:
            self._in_flight.pop(user_id, None)
        else:
            self._in_flight[user_id] = current - 1

    def check_and_record_llm(self, user_id: UUID) -> None:
        self._check_window(
            store=self._llm_timestamps,
            user_id=user_id,
            limit=self._llm_per_minute,
            label="LLM rate limit exceeded",
        )

    def check_and_record_vocab(self, user_id: UUID) -> None:
        self._check_window(
            store=self._vocab_timestamps,
            user_id=user_id,
            limit=self._vocab_per_minute,
            label="Vocabulary lookup rate limit exceeded",
        )

    def _check_window(
        self,
        *,
        store: dict[UUID, deque[float]],
        user_id: UUID,
        limit: int,
        label: str,
    ) -> None:
        now = self._clock()
        cutoff = now - self.WINDOW_SECONDS
        bucket = store.setdefault(user_id, deque())
        while bucket and bucket[0] <= cutoff:
            bucket.popleft()

        if len(bucket) >= limit:
            oldest = bucket[0]
            retry_after = max(1, math.ceil((oldest + self.WINDOW_SECONDS) - now))
            raise RateLimitedError(retry_after_seconds=retry_after, message=label)

        bucket.append(now)
