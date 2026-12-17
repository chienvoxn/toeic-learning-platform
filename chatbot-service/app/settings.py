from __future__ import annotations

import os
from typing import Literal

from pydantic import Field, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

EXPECTED_MIGRATION_EMBEDDING_DIM = 768
DEFAULT_GEMINI_CHAT_MODEL = "gemini-3.1-flash-lite"


class ConfigurationError(RuntimeError):
    """Raised when required service configuration is missing or invalid."""


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        populate_by_name=True,
        extra="ignore",
        case_sensitive=False,
    )

    jwt_secret: str = Field(default="", alias="JWT_SECRET")
    llm_mode: Literal["gemini", "fake", "auto"] = Field(default="gemini", alias="CHATBOT_LLM_MODE")
    gemini_api_key: str = Field(default="", alias="GEMINI_API_KEY")
    gemini_chat_model: str = Field(default=DEFAULT_GEMINI_CHAT_MODEL, alias="GEMINI_CHAT_MODEL")
    gemini_embedding_model: str = Field(
        default="models/gemini-embedding-001", alias="GEMINI_EMBEDDING_MODEL"
    )
    gemini_embedding_dim: int = Field(default=768, alias="GEMINI_EMBEDDING_DIM")

    chatbot_db_url: str = Field(
        default="postgresql+asyncpg://toeic:toeic@chatbot-db:5432/chatbot_db",
        alias="CHATBOT_DB_URL",
    )
    vocabulary_base_url: str = Field(
        default="http://vocabulary-service:8087", alias="VOCABULARY_BASE_URL"
    )
    content_base_url: str = Field(default="http://content-service:8085", alias="CONTENT_BASE_URL")

    feature_vocab: bool = Field(default=True, alias="CHATBOT_FEATURE_VOCAB")
    feature_tips: bool = Field(default=True, alias="CHATBOT_FEATURE_TIPS")
    feature_practice: bool = Field(default=True, alias="CHATBOT_FEATURE_PRACTICE")

    rag_min_score: float = Field(default=0.55, alias="CHATBOT_RAG_MIN_SCORE")
    rag_candidates: int = Field(default=20, alias="CHATBOT_RAG_CANDIDATES")
    rag_top_k: int = Field(default=4, alias="CHATBOT_RAG_TOP_K")
    rag_max_per_doc: int = Field(default=2, alias="CHATBOT_RAG_MAX_PER_DOC")
    rrf_k: int = Field(default=60, alias="CHATBOT_RRF_K")
    bm25_k1: float = Field(default=1.2, alias="CHATBOT_BM25_K1")
    bm25_b: float = Field(default=0.75, alias="CHATBOT_BM25_B")

    llm_rate_per_minute: int = Field(default=10, alias="CHATBOT_LLM_RATE_PER_MINUTE")
    vocab_rate_per_minute: int = Field(default=30, alias="CHATBOT_VOCAB_RATE_PER_MINUTE")
    max_concurrent_per_actor: int = Field(default=2, alias="CHATBOT_MAX_CONCURRENT_PER_ACTOR")
    turn_lease_seconds: int = Field(default=60, alias="CHATBOT_TURN_LEASE_SECONDS")
    turn_deadline_seconds: float = Field(default=25.0, alias="CHATBOT_TURN_DEADLINE_SECONDS")

    retention_days: int = Field(default=30, alias="CHATBOT_RETENTION_DAYS")
    purge_interval_minutes: int = Field(default=360, alias="CHATBOT_PURGE_INTERVAL_MINUTES")
    purge_enabled: bool = Field(default=True, alias="CHATBOT_PURGE_ENABLED")

    @model_validator(mode="after")
    def _validate_security_and_ai(self) -> Settings:
        os.environ["LANGSMITH_TRACING"] = "false"
        os.environ["LANGCHAIN_TRACING_V2"] = "false"

        if not self.jwt_secret or len(self.jwt_secret) < 32:
            raise ConfigurationError(
                "Missing or invalid JWT_SECRET (must be at least 32 characters)."
            )

        if self.gemini_embedding_dim != EXPECTED_MIGRATION_EMBEDDING_DIM:
            raise ConfigurationError(
                f"GEMINI_EMBEDDING_DIM ({self.gemini_embedding_dim}) does not match "
                f"schema vector dimension ({EXPECTED_MIGRATION_EMBEDDING_DIM})."
            )

        if self.llm_mode == "gemini" and not self.gemini_api_key.strip():
            raise ConfigurationError(
                "Missing GEMINI_API_KEY while CHATBOT_LLM_MODE is set to 'gemini'."
            )

        return self

    @property
    def effective_llm_mode(self) -> Literal["gemini", "fake"]:
        if self.llm_mode == "gemini":
            return "gemini"
        if self.llm_mode == "auto" and self.gemini_api_key.strip():
            return "gemini"
        return "fake"
