from __future__ import annotations

import json
import logging
import sys
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request, Response
from fastapi.responses import JSONResponse

from app.adapters.bm25_index import InMemoryBm25Index
from app.adapters.content_client import HttpContentCatalogClient
from app.adapters.gemini_embedding import (
    FakeFeatureHashEmbeddingAdapter,
    GeminiEmbeddingAdapter,
)
from app.adapters.gemini_llm import FakeDemoLlmAdapter, GeminiLlmAdapter
from app.adapters.security import JwtVerifier
from app.adapters.vocabulary_client import HttpVocabularyClient
from app.core.chat_service import ChatApplicationService
from app.core.policy import ActorRateLimiter
from app.core.ports import EmbeddingPort, LlmPort
from app.core.retrieval import HybridKnowledgeRetriever
from app.data.db import (
    check_db_health_and_vector_dim,
    create_engine_and_sessionmaker,
)
from app.data.knowledge_repository import SqlAlchemyKnowledgeRepository
from app.data.repositories import SqlAlchemyChatRepository
from app.entrypoints.conversations import router as conversations_router
from app.entrypoints.errors import get_request_id, register_exception_handlers
from app.jobs.purge import ConversationPurgeWorker
from app.settings import ConfigurationError, Settings

logging.basicConfig(
    level=logging.INFO,
    format="%(message)s",
    stream=sys.stdout,
)
log = logging.getLogger(__name__)


def build_ai_adapters(settings: Settings) -> tuple[LlmPort, EmbeddingPort]:
    if settings.effective_llm_mode == "gemini":
        llm: LlmPort = GeminiLlmAdapter(
            api_key=settings.gemini_api_key,
            model=settings.gemini_chat_model,
        )
        emb: EmbeddingPort = GeminiEmbeddingAdapter(
            api_key=settings.gemini_api_key,
            model=settings.gemini_embedding_model,
            dimension=settings.gemini_embedding_dim,
        )
        return llm, emb

    log.warning(
        json.dumps(
            {
                "event": "chatbot_fake_llm_mode_active",
                "configuredMode": settings.llm_mode,
                "note": "Running deterministic local LLM & embedding adapter (no external Gemini calls).",
            }
        )
    )
    return (
        FakeDemoLlmAdapter(),
        FakeFeatureHashEmbeddingAdapter(dimension=settings.gemini_embedding_dim),
    )


def create_app(
    settings: Settings | None = None,
    *,
    skip_startup_db_check: bool = False,
) -> FastAPI:
    try:
        cfg = settings if settings is not None else Settings()
    except ConfigurationError as exc:
        log.error(
            json.dumps(
                {
                    "event": "chatbot_configuration_error",
                    "message": str(exc),
                }
            )
        )
        raise

    engine, session_factory = create_engine_and_sessionmaker(cfg.chatbot_db_url)
    chat_repo = SqlAlchemyChatRepository(session_factory)
    knowledge_repo = SqlAlchemyKnowledgeRepository(session_factory)

    llm_adapter, embedding_adapter = build_ai_adapters(cfg)

    bm25_index = InMemoryBm25Index(
        revision_loader=knowledge_repo.get_current_revision,
        chunks_loader=knowledge_repo.load_published_chunks_with_revision,
        k1=cfg.bm25_k1,
        b=cfg.bm25_b,
    )

    retriever = HybridKnowledgeRetriever(
        embedding_port=embedding_adapter,
        dense_port=knowledge_repo,
        keyword_port=bm25_index,
        candidates_per_branch=cfg.rag_candidates,
        rrf_k=cfg.rrf_k,
        top_k=cfg.rag_top_k,
        max_per_doc=cfg.rag_max_per_doc,
        min_dense_score=cfg.rag_min_score,
    )

    rate_limiter = ActorRateLimiter(
        max_concurrent=cfg.max_concurrent_per_actor,
        llm_per_minute=cfg.llm_rate_per_minute,
        vocab_per_minute=cfg.vocab_rate_per_minute,
    )

    vocab_client = HttpVocabularyClient(cfg.vocabulary_base_url)
    catalog_client = HttpContentCatalogClient(cfg.content_base_url)

    chat_service = ChatApplicationService(
        repo=chat_repo,
        llm=llm_adapter,
        vocab_port=vocab_client,
        catalog_port=catalog_client,
        retriever=retriever,
        rate_limiter=rate_limiter,
        feature_vocab=cfg.feature_vocab,
        feature_tips=cfg.feature_tips,
        feature_practice=cfg.feature_practice,
        effective_llm_mode=cfg.effective_llm_mode,
        lease_seconds=cfg.turn_lease_seconds,
        deadline_seconds=cfg.turn_deadline_seconds,
    )

    purge_worker = ConversationPurgeWorker(
        repo=chat_repo,
        retention_days=cfg.retention_days,
        interval_minutes=cfg.purge_interval_minutes,
    )

    @asynccontextmanager
    async def lifespan(_app: FastAPI) -> AsyncIterator[None]:
        if not skip_startup_db_check:
            await check_db_health_and_vector_dim(engine, cfg.gemini_embedding_dim)
            await bm25_index.warm_up()
            if cfg.purge_enabled:
                purge_worker.start()
        try:
            yield
        finally:
            await purge_worker.stop()
            if isinstance(llm_adapter, GeminiLlmAdapter):
                await llm_adapter.aclose()
            if isinstance(embedding_adapter, GeminiEmbeddingAdapter):
                await embedding_adapter.aclose()
            await engine.dispose()

    app = FastAPI(
        title="TOEIC Chatbot Service",
        version="0.1.0",
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        lifespan=lifespan,
    )

    app.state.settings = cfg
    app.state.engine = engine
    app.state.chat_service = chat_service
    app.state.jwt_verifier = JwtVerifier(cfg.jwt_secret)
    app.state.bm25_index = bm25_index
    app.state.purge_worker = purge_worker

    @app.middleware("http")
    async def _request_id_middleware(request: Request, call_next: object) -> Response:
        rid = get_request_id(request)
        resp: Response = await call_next(request)  # type: ignore[operator]
        resp.headers["X-Request-ID"] = rid
        return resp

    register_exception_handlers(app)
    app.include_router(conversations_router)

    async def _health_check() -> JSONResponse:
        try:
            await check_db_health_and_vector_dim(engine, cfg.gemini_embedding_dim)
            return JSONResponse(
                status_code=200,
                content={"status": "UP", "llmMode": cfg.effective_llm_mode},
                headers={"Cache-Control": "no-store"},
            )
        except Exception:
            return JSONResponse(
                status_code=503,
                content={"status": "DOWN"},
                headers={"Cache-Control": "no-store"},
            )

    @app.get("/health", include_in_schema=False)
    async def health_internal() -> JSONResponse:
        return await _health_check()

    return app


def create_default_app() -> FastAPI:
    try:
        return create_app()
    except ConfigurationError:
        sys.exit(1)
