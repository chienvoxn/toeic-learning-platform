from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
from uuid import uuid4

from sqlalchemy import delete, or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.models import KnowledgeChunkRecord, ScoredChunk
from app.data.db import KnowledgeChunkRow, KnowledgeDocumentRow, KnowledgeRevisionRow


@dataclass(frozen=True, slots=True)
class ChunkDraft:
    ordinal: int
    section: str
    context_header: str
    part: int | None
    text: str
    token_count: int
    embedding: list[float]


class SqlAlchemyKnowledgeRepository:
    def __init__(self, session_factory: async_sessionmaker[AsyncSession]) -> None:
        self._session_factory = session_factory

    async def get_current_revision(self) -> int:
        async with self._session_factory() as session:
            rev = await session.scalar(
                select(KnowledgeRevisionRow.revision).where(KnowledgeRevisionRow.id == 1)
            )
            return int(rev) if rev is not None else 0

    async def load_published_chunks_with_revision(
        self,
    ) -> tuple[int, list[KnowledgeChunkRecord]]:
        async with self._session_factory() as session:
            rev = await session.scalar(
                select(KnowledgeRevisionRow.revision).where(KnowledgeRevisionRow.id == 1)
            )
            current_rev = int(rev) if rev is not None else 0

            stmt = (
                select(KnowledgeChunkRow, KnowledgeDocumentRow)
                .join(
                    KnowledgeDocumentRow,
                    KnowledgeChunkRow.document_id == KnowledgeDocumentRow.id,
                )
                .where(KnowledgeDocumentRow.status == "PUBLISHED")
                .order_by(
                    KnowledgeDocumentRow.doc_id.asc(),
                    KnowledgeChunkRow.ordinal.asc(),
                )
            )
            rows = (await session.execute(stmt)).all()
            records = [
                KnowledgeChunkRecord(
                    chunk_id=chunk.id,
                    doc_id=doc.doc_id,
                    doc_title=doc.title,
                    version=doc.version,
                    ordinal=chunk.ordinal,
                    section=chunk.section,
                    context_header=chunk.context_header,
                    part=chunk.part,
                    text=chunk.text,
                    token_count=chunk.token_count,
                )
                for chunk, doc in rows
            ]
            return current_rev, records

    async def search_published(
        self,
        query_vector: list[float],
        part: int | None,
        limit: int,
    ) -> list[ScoredChunk]:
        distance_expr = KnowledgeChunkRow.embedding.cosine_distance(query_vector)
        stmt = (
            select(KnowledgeChunkRow, KnowledgeDocumentRow, distance_expr.label("dist"))
            .join(
                KnowledgeDocumentRow,
                KnowledgeChunkRow.document_id == KnowledgeDocumentRow.id,
            )
            .where(KnowledgeDocumentRow.status == "PUBLISHED")
        )
        if part is not None:
            stmt = stmt.where(or_(KnowledgeChunkRow.part == part, KnowledgeChunkRow.part.is_(None)))

        stmt = stmt.order_by(distance_expr.asc()).limit(limit)

        async with self._session_factory() as session:
            rows = (await session.execute(stmt)).all()

        results: list[ScoredChunk] = []
        for chunk, doc, dist in rows:
            similarity = max(0.0, 1.0 - float(dist))
            results.append(
                ScoredChunk(
                    chunk=KnowledgeChunkRecord(
                        chunk_id=chunk.id,
                        doc_id=doc.doc_id,
                        doc_title=doc.title,
                        version=doc.version,
                        ordinal=chunk.ordinal,
                        section=chunk.section,
                        context_header=chunk.context_header,
                        part=chunk.part,
                        text=chunk.text,
                        token_count=chunk.token_count,
                    ),
                    score=similarity,
                )
            )
        return results

    async def ingest_document(
        self,
        *,
        doc_id: str,
        version: int,
        title: str,
        part: int | None,
        language: str,
        source: str,
        license_name: str,
        content_sha256: str,
        target_status: str,
        reviewed_by: str | None,
        embedding_model: str,
        chunks: list[ChunkDraft],
        now: datetime,
    ) -> bool:
        """Atomically ingests a document version. Returns True if written/updated, False if skipped (idempotent)."""
        if target_status not in ("DRAFT", "STAGING", "PUBLISHED", "ARCHIVED"):
            raise ValueError(f"Unsupported document status: {target_status}")

        async with self._session_factory() as session:
            async with session.begin():
                existing = await session.scalar(
                    select(KnowledgeDocumentRow)
                    .where(
                        KnowledgeDocumentRow.doc_id == doc_id,
                        KnowledgeDocumentRow.version == version,
                    )
                    .with_for_update()
                )
                if (
                    existing is not None
                    and existing.content_sha256 == content_sha256
                    and existing.status == target_status
                ):
                    return False

                if existing is not None:
                    await session.execute(
                        delete(KnowledgeDocumentRow).where(KnowledgeDocumentRow.id == existing.id)
                    )
                    await session.flush()

                # Stage first (Spec 7.2 step 6)
                staged_doc_uuid = uuid4()
                initial_status = "STAGING" if target_status == "PUBLISHED" else target_status
                doc_row = KnowledgeDocumentRow(
                    id=staged_doc_uuid,
                    doc_id=doc_id,
                    version=version,
                    title=title,
                    part=part,
                    language=language,
                    source=source,
                    license=license_name,
                    content_sha256=content_sha256,
                    status=initial_status,
                    reviewed_by=reviewed_by,
                    published_at=None,
                )
                session.add(doc_row)
                await session.flush()

                for ch in chunks:
                    session.add(
                        KnowledgeChunkRow(
                            id=uuid4(),
                            document_id=staged_doc_uuid,
                            ordinal=ch.ordinal,
                            section=ch.section,
                            context_header=ch.context_header,
                            part=ch.part,
                            text=ch.text,
                            token_count=ch.token_count,
                            embedding=ch.embedding,
                            embedding_model=embedding_model,
                        )
                    )
                await session.flush()

                if target_status == "PUBLISHED":
                    await session.execute(
                        update(KnowledgeDocumentRow)
                        .where(
                            KnowledgeDocumentRow.doc_id == doc_id,
                            KnowledgeDocumentRow.status == "PUBLISHED",
                            KnowledgeDocumentRow.id != staged_doc_uuid,
                        )
                        .values(status="ARCHIVED")
                    )
                    doc_row.status = "PUBLISHED"
                    doc_row.published_at = now
                    await self._bump_revision(session, now)

                return True

    async def archive_document(self, doc_id: str, now: datetime) -> int:
        async with self._session_factory() as session:
            async with session.begin():
                res = await session.execute(
                    update(KnowledgeDocumentRow)
                    .where(
                        KnowledgeDocumentRow.doc_id == doc_id,
                        KnowledgeDocumentRow.status == "PUBLISHED",
                    )
                    .values(status="ARCHIVED")
                )
                affected = int(res.rowcount or 0)  # type: ignore[attr-defined]
                if affected > 0:
                    await self._bump_revision(session, now)
                return affected

    async def _bump_revision(self, session: AsyncSession, now: datetime) -> None:
        rev_row = await session.scalar(
            select(KnowledgeRevisionRow).where(KnowledgeRevisionRow.id == 1).with_for_update()
        )
        if rev_row is None:
            session.add(KnowledgeRevisionRow(id=1, revision=1, updated_at=now))
        else:
            rev_row.revision = int(rev_row.revision) + 1
            rev_row.updated_at = now
