from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
from enum import StrEnum
from uuid import UUID


class Intent(StrEnum):
    GREETING = "GREETING"
    CAPABILITIES = "CAPABILITIES"
    SMALL_TALK = "SMALL_TALK"
    OUT_OF_SCOPE = "OUT_OF_SCOPE"
    EXAM_SOLVING = "EXAM_SOLVING"
    VOCABULARY = "VOCABULARY"
    TOEIC_TIP = "TOEIC_TIP"
    PRACTICE_SUGGESTION = "PRACTICE_SUGGESTION"
    CLARIFY = "CLARIFY"


class AnswerStatus(StrEnum):
    ANSWERED = "ANSWERED"
    PARTIAL = "PARTIAL"
    CLARIFICATION_REQUIRED = "CLARIFICATION_REQUIRED"
    REFUSED = "REFUSED"


class TurnStatus(StrEnum):
    RUNNING = "RUNNING"
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"
    CANCELLED = "CANCELLED"


class MessageRole(StrEnum):
    USER = "USER"
    ASSISTANT = "ASSISTANT"


class SourceType(StrEnum):
    VOCABULARY = "VOCABULARY"
    KNOWLEDGE = "KNOWLEDGE"
    CATALOG = "CATALOG"


class WarningCode(StrEnum):
    SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE"
    CITATION_REMOVED = "CITATION_REMOVED"
    FEATURE_DISABLED = "FEATURE_DISABLED"
    LEARNER_ONLY = "LEARNER_ONLY"


@dataclass(frozen=True, slots=True)
class Actor:
    user_id: UUID
    roles: frozenset[str]
    permissions: frozenset[str]
    raw_bearer: str

    def has_role(self, role: str) -> bool:
        return role in self.roles

    def is_learner(self) -> bool:
        return "LEARNER" in self.roles

    def can(self, permission: str) -> bool:
        return permission in self.permissions or "ADMIN" in self.roles


@dataclass(frozen=True, slots=True)
class SourceRef:
    type: SourceType
    ref_id: str
    label: str
    deck_id: str | None = None


@dataclass(frozen=True, slots=True)
class IntentClassification:
    intent: Intent
    confidence: float
    language: str = "vi"
    word: str | None = None
    part: int | None = None
    search_query: str | None = None
    input_tokens: int = 0
    output_tokens: int = 0
    used_llm: bool = False


@dataclass(frozen=True, slots=True)
class LlmGeneration:
    text: str
    cited_ids: tuple[str, ...] = ()
    input_tokens: int = 0
    output_tokens: int = 0


@dataclass(frozen=True, slots=True)
class VocabularyCard:
    card_id: UUID
    deck_id: UUID
    english_word: str
    ipa: str | None
    part_of_speech: str | None
    vietnamese_meaning: str
    example_sentence_en: str | None
    example_sentence_vi: str | None
    toeic_tip: str | None
    saved: bool = False


@dataclass(frozen=True, slots=True)
class QuizSummary:
    quiz_id: UUID
    title: str
    part: int
    premium: bool
    question_count: int


@dataclass(frozen=True, slots=True)
class KnowledgeChunkRecord:
    chunk_id: UUID
    doc_id: str
    doc_title: str
    version: int
    ordinal: int
    section: str
    context_header: str
    part: int | None
    text: str
    token_count: int


@dataclass(frozen=True, slots=True)
class ScoredChunk:
    chunk: KnowledgeChunkRecord
    score: float


@dataclass(frozen=True, slots=True)
class Conversation:
    id: UUID
    owner_id: UUID
    title: str
    created_at: datetime
    updated_at: datetime
    deleted_at: datetime | None = None


@dataclass(frozen=True, slots=True)
class MessageRecord:
    id: UUID
    conversation_id: UUID
    turn_id: UUID
    role: MessageRole
    content: str
    status: AnswerStatus | None
    intent: Intent | None
    sources: tuple[SourceRef, ...] = ()
    warnings: tuple[WarningCode, ...] = ()
    created_at: datetime = field(default_factory=datetime.now)


@dataclass(frozen=True, slots=True)
class SendMessageResult:
    turn_id: UUID
    message_id: UUID
    status: AnswerStatus
    intent: Intent
    answer: str
    sources: tuple[SourceRef, ...] = ()
    warnings: tuple[WarningCode, ...] = ()


@dataclass(frozen=True, slots=True)
class FeatureCapabilities:
    vocabulary: bool
    tips: bool
    practice: bool
    llm_mode: str = "gemini"


@dataclass(frozen=True, slots=True)
class PaginatedList[T]:
    items: list[T]
    next_cursor: str | None = None


# Domain Exceptions
class ChatDomainError(Exception):
    def __init__(self, status_code: int, code: str, message: str) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message


class InvalidParameterError(ChatDomainError):
    def __init__(self, message: str) -> None:
        super().__init__(400, "INVALID_PARAMETER", message)


class UnauthorizedError(ChatDomainError):
    def __init__(self, message: str = "Unauthorized") -> None:
        super().__init__(401, "UNAUTHORIZED", message)


class NotFoundError(ChatDomainError):
    def __init__(self, message: str = "Resource not found") -> None:
        super().__init__(404, "NOT_FOUND", message)


class TurnInProgressError(ChatDomainError):
    def __init__(
        self, message: str = "A message turn is already in progress for this conversation"
    ) -> None:
        super().__init__(409, "TURN_IN_PROGRESS", message)


class IdempotencyConflictError(ChatDomainError):
    def __init__(
        self, message: str = "clientMessageId already used with a different message payload"
    ) -> None:
        super().__init__(409, "IDEMPOTENCY_CONFLICT", message)


class RateLimitedError(ChatDomainError):
    def __init__(self, retry_after_seconds: int, message: str = "Too many requests") -> None:
        super().__init__(429, "RATE_LIMITED", message)
        self.retry_after_seconds = max(1, retry_after_seconds)


class DependencyUnavailableError(ChatDomainError):
    def __init__(self, message: str = "Upstream dependency unavailable") -> None:
        super().__init__(503, "DEPENDENCY_UNAVAILABLE", message)


class UpstreamTimeoutError(ChatDomainError):
    def __init__(self, message: str = "Turn processing timed out") -> None:
        super().__init__(504, "UPSTREAM_TIMEOUT", message)
