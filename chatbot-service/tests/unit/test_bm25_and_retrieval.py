from __future__ import annotations

import math
from uuid import uuid4

import pytest

from app.adapters.bm25_index import (
    InMemoryBm25Index,
    build_bm25_snapshot,
    score_bm25_snapshot,
    tokenize_bm25,
)
from app.adapters.gemini_embedding import FakeFeatureHashEmbeddingAdapter
from app.core.models import KnowledgeChunkRecord, ScoredChunk
from app.core.retrieval import HybridKnowledgeRetriever, fuse_rrf


def _make_chunk(
    *,
    doc_id: str = "part5-tips",
    ordinal: int = 0,
    part: int | None = 5,
    header: str = "Part 5",
    text: str = "despite noun phrase",
) -> KnowledgeChunkRecord:
    return KnowledgeChunkRecord(
        chunk_id=uuid4(),
        doc_id=doc_id,
        doc_title=f"Title {doc_id}",
        version=1,
        ordinal=ordinal,
        section="Section",
        context_header=header,
        part=part,
        text=text,
        token_count=20,
    )


def test_bm25_tokenizer_accents_hyphen_numbers_bigrams_and_connectors() -> None:
    tokens = tokenize_bm25("Mẹo từ loại Part 5: well-known, despite & although!")
    # Accented + unaccented
    assert "mẹo" in tokens
    assert "meo" in tokens
    # Hyphenated compound and numbers kept
    assert "well-known" in tokens
    assert "part" in tokens
    assert "5" in tokens
    # Vietnamese bigram + unaccented bigram
    assert "từ_loại" in tokens
    assert "tu_loai" in tokens
    # Grammar connectors preserved (not removed as stopwords)
    assert "despite" in tokens
    assert "although" in tokens

    # Query without Vietnamese diacritics shares unaccented tokens
    unaccented_query = tokenize_bm25("meo tu loai part 5")
    assert "meo" in unaccented_query
    assert "tu_loai" in unaccented_query


def test_bm25_exact_hand_calculated_score_on_3_chunks() -> None:
    # 3 pure ASCII chunks (no diacritics) so token lists are exact and easy to verify by hand:
    # header="alpha" (counted 2x) + body
    c1 = _make_chunk(doc_id="d1", header="alpha", text="despite clause")
    c2 = _make_chunk(doc_id="d2", header="beta", text="although subject verb")
    c3 = _make_chunk(doc_id="d3", header="gamma", text="because reason")

    snap = build_bm25_snapshot(1, [c1, c2, c3])

    # Token check:
    # c1 header tokenize("alpha") -> ["alpha"] (x2 = 2)
    # c1 body tokenize("despite clause") -> ["despite", "clause", "despite_clause"] (x1 = 3)
    # dl(c1) = 5
    # c2 header ["beta"] (2), body ["although","subject","verb","although_subject","subject_verb"] (5) -> dl(c2) = 7
    # c3 header ["gamma"] (2), body ["because","reason","because_reason"] (3) -> dl(c3) = 5
    # avgdl = (5 + 7 + 5) / 3 = 17 / 3
    expected_avgdl = 17.0 / 3.0
    assert math.isclose(snap.avgdl, expected_avgdl, rel_tol=1e-9)

    # Query: "despite" -> df("despite") = 1 out of N = 3
    # idf = ln(1 + (3 - 1 + 0.5) / (1 + 0.5)) = ln(1 + 2.5 / 1.5) = ln(8/3)
    k1, b = 1.2, 0.75
    expected_idf = math.log(1.0 + 2.5 / 1.5)
    tf = 1
    expected_score = (
        expected_idf * (tf * (k1 + 1.0)) / (tf + k1 * (1.0 - b + b * (5.0 / expected_avgdl)))
    )

    hits = score_bm25_snapshot(snap, "despite", part=5, limit=5, k1=k1, b=b)
    assert len(hits) == 1
    assert hits[0].chunk.chunk_id == c1.chunk_id
    assert math.isclose(hits[0].score, expected_score, rel_tol=1e-9)


async def test_bm25_rebuilds_atomically_when_revision_increments() -> None:
    c_old = _make_chunk(doc_id="old-doc", header="part 5", text="despite noun")
    c_new = _make_chunk(doc_id="new-doc", header="part 5", text="although clause")
    state: dict[str, object] = {"rev": 1, "chunks": [c_old]}

    async def get_rev() -> int:
        return int(state["rev"])  # type: ignore[call-overload]

    async def get_chunks() -> tuple[int, list[KnowledgeChunkRecord]]:
        return int(state["rev"]), list(state["chunks"])  # type: ignore[call-overload]

    idx = InMemoryBm25Index(revision_loader=get_rev, chunks_loader=get_chunks)
    await idx.warm_up()
    assert idx.current_revision == 1

    res1 = await idx.search_published("despite", part=5, limit=5)
    assert len(res1) == 1 and res1[0].chunk.doc_id == "old-doc"

    # Simulate publish/archive bumping revision
    state["rev"] = 2
    state["chunks"] = [c_new]

    res2 = await idx.search_published("despite", part=5, limit=5)
    assert res2 == []
    res3 = await idx.search_published("although", part=5, limit=5)
    assert len(res3) == 1 and res3[0].chunk.doc_id == "new-doc"
    assert idx.current_revision == 2


def test_rrf_fusion_and_max_2_chunks_per_document() -> None:
    d1_c0 = _make_chunk(doc_id="docA", ordinal=0)
    d1_c1 = _make_chunk(doc_id="docA", ordinal=1)
    d1_c2 = _make_chunk(doc_id="docA", ordinal=2)
    d2_c0 = _make_chunk(doc_id="docB", ordinal=0)

    dense = [
        ScoredChunk(d1_c0, 0.90),
        ScoredChunk(d1_c1, 0.85),
        ScoredChunk(d1_c2, 0.80),
        ScoredChunk(d2_c0, 0.70),
    ]
    bm25 = [
        ScoredChunk(d2_c0, 5.0),
        ScoredChunk(d1_c0, 4.0),
    ]

    fused = fuse_rrf(dense_hits=dense, bm25_hits=bm25, rrf_k=60, max_per_doc=2, top_k=4)
    # docA has 3 candidates but max_per_doc=2 must cap docA at 2 chunks!
    doc_a_selected = [c for c in fused if c.doc_id == "docA"]
    assert len(doc_a_selected) == 2
    # d1_c0 (1/61 + 1/62) and d2_c0 (1/64 + 1/61) both appeared in 2 branches -> top 2!
    assert fused[0].chunk_id == d1_c0.chunk_id
    assert fused[1].chunk_id == d2_c0.chunk_id


@pytest.mark.parametrize(
    "best_dense,same_top1,expect_below",
    [
        (0.60, False, False),  # Passes via dense >= 0.55
        (0.40, True, False),  # Passes via top-1 consensus across dense & BM25
        (0.40, False, True),  # Below threshold -> refused to hallucinate
    ],
)
async def test_hybrid_retriever_threshold_and_part_relaxation(
    best_dense: float,
    same_top1: bool,
    expect_below: bool,
) -> None:
    c1 = _make_chunk(doc_id="doc1", part=5)
    c2 = _make_chunk(doc_id="doc2", part=5)

    class StubDense:
        async def search_published(
            self, query_vector: list[float], part: int | None, limit: int
        ) -> list[ScoredChunk]:
            if part == 7:
                return []  # Force part filter relaxation!
            return [ScoredChunk(c1, best_dense), ScoredChunk(c2, 0.30)]

    class StubKeyword:
        async def search_published(
            self, query_text: str, part: int | None, limit: int
        ) -> list[ScoredChunk]:
            if part == 7:
                return []
            top = c1 if same_top1 else c2
            return [ScoredChunk(top, 3.5)]

    retriever = HybridKnowledgeRetriever(
        embedding_port=FakeFeatureHashEmbeddingAdapter(),
        dense_port=StubDense(),
        keyword_port=StubKeyword(),
        min_dense_score=0.55,
    )

    outcome = await retriever.retrieve("mẹo làm bài", part=7)
    assert outcome.part_filter_relaxed is True
    assert outcome.below_threshold is expect_below
