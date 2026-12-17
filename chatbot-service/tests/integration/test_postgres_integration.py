from __future__ import annotations

import os
from datetime import UTC, datetime, timedelta
from pathlib import Path
from uuid import uuid4

import pytest
from sqlalchemy import text

from app.adapters.bm25_index import InMemoryBm25Index
from app.adapters.gemini_embedding import FakeFeatureHashEmbeddingAdapter
from app.core.models import (
    AnswerStatus,
    Intent,
    TurnInProgressError,
)
from app.data.db import (
    check_db_health_and_vector_dim,
    create_engine_and_sessionmaker,
)
from app.data.knowledge_repository import ChunkDraft, SqlAlchemyKnowledgeRepository
from app.data.repositories import SqlAlchemyChatRepository
from app.jobs.purge import ConversationPurgeWorker
from scripts.ingest_knowledge import ingest_directory

TEST_DB_URL = os.environ.get("CHATBOT_TEST_DB_URL")

pytestmark = pytest.mark.skipif(
    not TEST_DB_URL,
    reason="Set CHATBOT_TEST_DB_URL to run PostgreSQL + pgvector integration tests",
)


class _ManualClock:
    def __init__(self, initial: datetime) -> None:
        self.current = initial

    def now(self) -> datetime:
        return self.current


async def test_pgvector_dim_guard_turn_lease_soft_delete_and_30d_purge() -> None:
    assert TEST_DB_URL is not None
    engine, session_factory = create_engine_and_sessionmaker(TEST_DB_URL)
    try:
        await check_db_health_and_vector_dim(engine, 768)
        with pytest.raises(RuntimeError, match="vector dimension mismatch"):
            await check_db_health_and_vector_dim(engine, 384)

        repo = SqlAlchemyChatRepository(session_factory)
        owner = uuid4()
        t0 = datetime(2026, 12, 17, 7, 0, 0, tzinfo=UTC)
        conv = await repo.create_conversation(owner, "Integration Test", t0)

        # Start turn 1 with 60s lease
        out1 = await repo.begin_turn(
            owner_id=owner,
            conversation_id=conv.id,
            client_message_id=uuid4(),
            payload_hash="hash1",
            now=t0,
            lease_expires_at=t0 + timedelta(seconds=60),
        )
        assert out1.turn_id is not None

        # Concurrent turn 2 on same conversation -> 409 TURN_IN_PROGRESS
        with pytest.raises(TurnInProgressError):
            await repo.begin_turn(
                owner_id=owner,
                conversation_id=conv.id,
                client_message_id=uuid4(),
                payload_hash="hash2",
                now=t0 + timedelta(seconds=5),
                lease_expires_at=t0 + timedelta(seconds=65),
            )

        # After lease expires (t0 + 61s), new turn 3 succeeds and marks turn 1 FAILED
        t_expired = t0 + timedelta(seconds=61)
        out3 = await repo.begin_turn(
            owner_id=owner,
            conversation_id=conv.id,
            client_message_id=uuid4(),
            payload_hash="hash3",
            now=t_expired,
            lease_expires_at=t_expired + timedelta(seconds=60),
        )
        assert out3.turn_id is not None

        # Stale worker 1 tries to write after lease expired -> rejected (returns None)
        stale_write = await repo.complete_turn(
            turn_id=out1.turn_id,
            conversation_id=conv.id,
            user_message="late",
            intent=Intent.GREETING,
            status=AnswerStatus.ANSWERED,
            answer="stale",
            sources=(),
            warnings=(),
            llm_calls=0,
            input_tokens=0,
            output_tokens=0,
            now=t_expired + timedelta(seconds=1),
        )
        assert stale_write is None

        # Soft delete while turn 3 is RUNNING -> cancels turn 3 and drops late completion
        deleted = await repo.soft_delete_conversation(
            owner, conv.id, t_expired + timedelta(seconds=2)
        )
        assert deleted is True

        late_deleted_write = await repo.complete_turn(
            turn_id=out3.turn_id,
            conversation_id=conv.id,
            user_message="after delete",
            intent=Intent.GREETING,
            status=AnswerStatus.ANSWERED,
            answer="should drop",
            sources=(),
            warnings=(),
            llm_calls=0,
            input_tokens=0,
            output_tokens=0,
            now=t_expired + timedelta(seconds=3),
        )
        assert late_deleted_write is None

        # M1-09: 30-day hard purge job with fake clock
        recent_deleted = await repo.create_conversation(owner, "Recent Deleted", t0)
        await repo.soft_delete_conversation(owner, recent_deleted.id, t0 - timedelta(days=5))

        old_deleted = await repo.create_conversation(owner, "Old Deleted", t0)
        await repo.soft_delete_conversation(owner, old_deleted.id, t0 - timedelta(days=31))

        clock = _ManualClock(t0)
        worker1 = ConversationPurgeWorker(repo=repo, retention_days=30, clock=clock)
        worker2 = ConversationPurgeWorker(repo=repo, retention_days=30, clock=clock)

        await worker1.run_once()
        # Re-running is idempotent and error-free
        assert await worker2.run_once() == 0

        async with session_factory() as s:
            old_exists = await s.scalar(
                text("SELECT COUNT(*) FROM conversations WHERE id = :id").bindparams(
                    id=old_deleted.id
                )
            )
            recent_exists = await s.scalar(
                text("SELECT COUNT(*) FROM conversations WHERE id = :id").bindparams(
                    id=recent_deleted.id
                )
            )
            assert old_exists == 0
            assert recent_exists == 1
    finally:
        await engine.dispose()


async def test_knowledge_ingest_idempotency_and_archive_visibility() -> None:
    assert TEST_DB_URL is not None
    engine, session_factory = create_engine_and_sessionmaker(TEST_DB_URL)
    try:
        kb_repo = SqlAlchemyKnowledgeRepository(session_factory)
        embedder = FakeFeatureHashEmbeddingAdapter(768)
        bm25 = InMemoryBm25Index(
            revision_loader=kb_repo.get_current_revision,
            chunks_loader=kb_repo.load_published_chunks_with_revision,
        )

        knowledge_dir = Path(__file__).resolve().parents[2] / "knowledge"
        file_count = len(list(knowledge_dir.rglob("*.md")))
        first_run = await ingest_directory(tips_dir=knowledge_dir, repo=kb_repo, embedder=embedder)
        assert first_run["files"] == file_count
        revision = await kb_repo.get_current_revision()

        # Re-running ingest is idempotent (0 new writes)
        second_run = await ingest_directory(tips_dir=knowledge_dir, repo=kb_repo, embedder=embedder)
        assert second_run["ingested"] == 0
        assert second_run["skipped"] == file_count
        assert await kb_repo.get_current_revision() == revision

        # DRAFT document must never appear in dense or BM25
        draft_vec = await embedder.embed_query("secret draft quantum tip")
        await kb_repo.ingest_document(
            doc_id="test-draft-only",
            version=1,
            title="Draft Tip",
            part=5,
            language="vi",
            source="test",
            license_name="internal",
            content_sha256="a" * 64,
            target_status="DRAFT",
            reviewed_by=None,
            embedding_model=embedder.model_name,
            chunks=[
                ChunkDraft(
                    ordinal=0,
                    section="Draft",
                    context_header="Draft",
                    part=5,
                    text="secret draft quantum tip",
                    token_count=10,
                    embedding=draft_vec,
                )
            ],
            now=datetime.now(UTC),
        )
        dense_draft = await kb_repo.search_published(draft_vec, part=5, limit=10)
        assert all(h.chunk.doc_id != "test-draft-only" for h in dense_draft)
        bm25_draft = await bm25.search_published("quantum", part=5, limit=10)
        assert all(h.chunk.doc_id != "test-draft-only" for h in bm25_draft)

        # M2-05: Archiving a published document immediately removes it from both branches
        pub_doc_id = f"temp-pub-{uuid4().hex[:8]}"
        pub_vec = await embedder.embed_query("unique xylophone grammar rule")
        await kb_repo.ingest_document(
            doc_id=pub_doc_id,
            version=1,
            title="Temp Published",
            part=5,
            language="vi",
            source="test",
            license_name="internal",
            content_sha256="b" * 64,
            target_status="PUBLISHED",
            reviewed_by="Owner",
            embedding_model=embedder.model_name,
            chunks=[
                ChunkDraft(
                    ordinal=0,
                    section="Rule",
                    context_header="Temp Published › Rule",
                    part=5,
                    text="unique xylophone grammar rule",
                    token_count=10,
                    embedding=pub_vec,
                )
            ],
            now=datetime.now(UTC),
        )
        assert any(
            h.chunk.doc_id == pub_doc_id
            for h in await bm25.search_published("xylophone", part=5, limit=5)
        )

        await kb_repo.archive_document(pub_doc_id, datetime.now(UTC))
        assert all(
            h.chunk.doc_id != pub_doc_id
            for h in await kb_repo.search_published(pub_vec, part=5, limit=10)
        )
        assert all(
            h.chunk.doc_id != pub_doc_id
            for h in await bm25.search_published("xylophone", part=5, limit=5)
        )
    finally:
        await engine.dispose()
