from __future__ import annotations

from datetime import datetime
from typing import Protocol
from uuid import UUID

from app.core.models import (
    AnswerStatus,
    Conversation,
    Intent,
    IntentClassification,
    LlmGeneration,
    MessageRecord,
    PaginatedList,
    QuizSummary,
    ScoredChunk,
    SendMessageResult,
    SourceRef,
    VocabularyCard,
    WarningCode,
)


class ClockPort(Protocol):
    def now(self) -> datetime: ...


class LlmPort(Protocol):
    async def classify_intent(
        self,
        message: str,
        history: list[MessageRecord],
    ) -> IntentClassification: ...

    async def generate_answer(
        self,
        system_prompt: str,
        user_prompt: str,
        valid_source_ids: set[str] | None = None,
    ) -> LlmGeneration: ...


class EmbeddingPort(Protocol):
    @property
    def model_name(self) -> str: ...

    @property
    def dimension(self) -> int: ...

    async def embed_documents(self, texts: list[str]) -> list[list[float]]: ...

    async def embed_query(self, text: str) -> list[float]: ...


class VocabularyLookupOutcome:
    """Result union for VocabularyPort.lookup."""

    def __init__(
        self,
        *,
        card: VocabularyCard | None = None,
        not_found: bool = False,
        invalid_word: bool = False,
        forbidden_non_learner: bool = False,
        unavailable: bool = False,
    ) -> None:
        self.card = card
        self.not_found = not_found
        self.invalid_word = invalid_word
        self.forbidden_non_learner = forbidden_non_learner
        self.unavailable = unavailable


class VocabularyPort(Protocol):
    async def lookup(self, word: str, bearer_token: str) -> VocabularyLookupOutcome: ...


class CatalogOutcome:
    def __init__(
        self,
        *,
        quizzes: list[QuizSummary] | None = None,
        unavailable: bool = False,
    ) -> None:
        self.quizzes = quizzes or []
        self.unavailable = unavailable


class CatalogPort(Protocol):
    async def list_published(self, bearer_token: str) -> CatalogOutcome: ...


class DenseSearchPort(Protocol):
    async def search_published(
        self,
        query_vector: list[float],
        part: int | None,
        limit: int,
    ) -> list[ScoredChunk]: ...


class KeywordSearchPort(Protocol):
    async def search_published(
        self,
        query_text: str,
        part: int | None,
        limit: int,
    ) -> list[ScoredChunk]: ...


class BeginTurnOutcome:
    def __init__(
        self,
        *,
        turn_id: UUID | None = None,
        cached_result: SendMessageResult | None = None,
        recent_messages: list[MessageRecord] | None = None,
    ) -> None:
        self.turn_id = turn_id
        self.cached_result = cached_result
        self.recent_messages = recent_messages or []


class ChatRepository(Protocol):
    async def create_conversation(
        self, owner_id: UUID, title: str, now: datetime
    ) -> Conversation: ...

    async def list_conversations(
        self, owner_id: UUID, cursor: str | None, limit: int
    ) -> PaginatedList[Conversation]: ...

    async def get_conversation(
        self, owner_id: UUID, conversation_id: UUID
    ) -> Conversation | None: ...

    async def list_messages(
        self, owner_id: UUID, conversation_id: UUID, cursor: str | None, limit: int
    ) -> PaginatedList[MessageRecord]: ...

    async def soft_delete_conversation(
        self, owner_id: UUID, conversation_id: UUID, now: datetime
    ) -> bool: ...

    async def begin_turn(
        self,
        *,
        owner_id: UUID,
        conversation_id: UUID,
        client_message_id: UUID,
        payload_hash: str,
        now: datetime,
        lease_expires_at: datetime,
        history_limit: int = 6,
    ) -> BeginTurnOutcome: ...

    async def complete_turn(
        self,
        *,
        turn_id: UUID,
        conversation_id: UUID,
        user_message: str,
        intent: Intent,
        status: AnswerStatus,
        answer: str,
        sources: tuple[SourceRef, ...],
        warnings: tuple[WarningCode, ...],
        llm_calls: int,
        input_tokens: int,
        output_tokens: int,
        now: datetime,
    ) -> SendMessageResult | None: ...

    async def fail_turn(
        self,
        *,
        turn_id: UUID,
        error_code: str,
        now: datetime,
    ) -> None: ...

    async def purge_expired_conversations(
        self,
        *,
        cutoff: datetime,
        batch_size: int = 500,
    ) -> int: ...
