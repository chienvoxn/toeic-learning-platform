from __future__ import annotations

from datetime import datetime
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field


class CreateConversationRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    title: str | None = Field(default=None)


class ConversationResponse(BaseModel):
    id: UUID
    title: str
    createdAt: datetime
    updatedAt: datetime


class ConversationListResponse(BaseModel):
    items: list[ConversationResponse]
    nextCursor: str | None = None


class SourceRefResponse(BaseModel):
    type: str
    refId: str
    label: str
    deckId: str | None = None


class MessageItemResponse(BaseModel):
    id: UUID
    turnId: UUID
    role: str
    content: str
    status: str | None = None
    intent: str | None = None
    sources: list[SourceRefResponse] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)
    createdAt: datetime


class MessageListResponse(BaseModel):
    items: list[MessageItemResponse]
    nextCursor: str | None = None


class SendMessageRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    clientMessageId: UUID
    message: str


class SendMessageResponse(BaseModel):
    turnId: UUID
    messageId: UUID
    status: str
    intent: str
    answer: str
    sources: list[SourceRefResponse] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)


class CapabilitiesResponse(BaseModel):
    vocabulary: bool
    tips: bool
    practice: bool
    llmMode: str


class ErrorResponse(BaseModel):
    code: str
    message: str
    requestId: str
