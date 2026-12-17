from __future__ import annotations

from dataclasses import dataclass
from uuid import UUID

from app.core.models import KnowledgeChunkRecord, ScoredChunk
from app.core.ports import DenseSearchPort, EmbeddingPort, KeywordSearchPort


@dataclass(frozen=True, slots=True)
class RetrievalOutcome:
    chunks: list[KnowledgeChunkRecord]
    below_threshold: bool
    part_filter_relaxed: bool
    best_dense_score: float


class HybridKnowledgeRetriever:
    """Hybrid Dense (pgvector) + Okapi BM25 retriever fused via RRF (Spec 7.3)."""

    def __init__(
        self,
        *,
        embedding_port: EmbeddingPort,
        dense_port: DenseSearchPort,
        keyword_port: KeywordSearchPort,
        candidates_per_branch: int = 20,
        rrf_k: int = 60,
        top_k: int = 4,
        max_per_doc: int = 2,
        min_dense_score: float = 0.55,
    ) -> None:
        self._embedding = embedding_port
        self._dense = dense_port
        self._keyword = keyword_port
        self._candidates = candidates_per_branch
        self._rrf_k = rrf_k
        self._top_k = top_k
        self._max_per_doc = max_per_doc
        self._min_dense_score = min_dense_score

    async def retrieve(
        self,
        search_query: str,
        part: int | None,
    ) -> RetrievalOutcome:
        query_vec = await self._embedding.embed_query(search_query)
        dense_hits = await self._dense.search_published(
            query_vec, part=part, limit=self._candidates
        )
        bm25_hits = await self._keyword.search_published(
            search_query, part=part, limit=self._candidates
        )

        relaxed = False
        if part is not None and not dense_hits and not bm25_hits:
            relaxed = True
            dense_hits = await self._dense.search_published(
                query_vec, part=None, limit=self._candidates
            )
            bm25_hits = await self._keyword.search_published(
                search_query, part=None, limit=self._candidates
            )

        if not dense_hits and not bm25_hits:
            return RetrievalOutcome(
                chunks=[],
                below_threshold=True,
                part_filter_relaxed=relaxed,
                best_dense_score=0.0,
            )

        best_dense = dense_hits[0].score if dense_hits else 0.0
        same_top1 = (
            bool(dense_hits)
            and bool(bm25_hits)
            and dense_hits[0].chunk.chunk_id == bm25_hits[0].chunk.chunk_id
        )

        if best_dense < self._min_dense_score and not same_top1:
            return RetrievalOutcome(
                chunks=[],
                below_threshold=True,
                part_filter_relaxed=relaxed,
                best_dense_score=best_dense,
            )

        fused = fuse_rrf(
            dense_hits=dense_hits,
            bm25_hits=bm25_hits,
            rrf_k=self._rrf_k,
            max_per_doc=self._max_per_doc,
            top_k=self._top_k,
        )
        return RetrievalOutcome(
            chunks=fused,
            below_threshold=False,
            part_filter_relaxed=relaxed,
            best_dense_score=best_dense,
        )


def fuse_rrf(
    *,
    dense_hits: list[ScoredChunk],
    bm25_hits: list[ScoredChunk],
    rrf_k: int = 60,
    max_per_doc: int = 2,
    top_k: int = 4,
) -> list[KnowledgeChunkRecord]:
    by_id: dict[UUID, KnowledgeChunkRecord] = {}
    rrf_scores: dict[UUID, float] = {}
    dense_scores: dict[UUID, float] = {}

    for rank_idx, item in enumerate(dense_hits, start=1):
        cid = item.chunk.chunk_id
        by_id[cid] = item.chunk
        rrf_scores[cid] = rrf_scores.get(cid, 0.0) + 1.0 / (rrf_k + rank_idx)
        dense_scores[cid] = item.score

    for rank_idx, item in enumerate(bm25_hits, start=1):
        cid = item.chunk.chunk_id
        by_id[cid] = item.chunk
        rrf_scores[cid] = rrf_scores.get(cid, 0.0) + 1.0 / (rrf_k + rank_idx)

    ranked_ids = sorted(
        rrf_scores.keys(),
        key=lambda cid: (
            rrf_scores[cid],
            dense_scores.get(cid, 0.0),
            -by_id[cid].ordinal,
        ),
        reverse=True,
    )

    doc_counts: dict[str, int] = {}
    selected: list[KnowledgeChunkRecord] = []
    for cid in ranked_ids:
        chunk = by_id[cid]
        count = doc_counts.get(chunk.doc_id, 0)
        if count >= max_per_doc:
            continue
        doc_counts[chunk.doc_id] = count + 1
        selected.append(chunk)
        if len(selected) >= top_k:
            break

    return selected
