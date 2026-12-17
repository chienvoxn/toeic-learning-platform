from __future__ import annotations

import asyncio
import math
import re
import unicodedata
from collections import Counter
from collections.abc import Awaitable, Callable
from dataclasses import dataclass

from app.core.models import KnowledgeChunkRecord, ScoredChunk

# Fixed bilingual stopword list — intentionally preserves grammar connectors
# such as 'despite', 'although', 'because', 'however', 'unless', 'while', 'since' (Spec 7.3.2)
STOPWORDS: frozenset[str] = frozenset(
    {
        "là",
        "của",
        "và",
        "các",
        "những",
        "một",
        "có",
        "cho",
        "trong",
        "với",
        "thì",
        "mà",
        "ở",
        "để",
        "này",
        "đó",
        "khi",
        "như",
        "về",
        "hay",
        "hoặc",
        "cần",
        "được",
        "the",
        "a",
        "an",
        "of",
        "to",
        "in",
        "is",
        "are",
        "for",
        "on",
        "with",
        "at",
        "by",
        "it",
        "be",
        "this",
        "that",
    }
)

_TOKEN_RE = re.compile(r"[^\W_]+(?:['-][^\W_]+)*", re.UNICODE)


def strip_accents(text: str) -> str:
    replaced = text.replace("đ", "d").replace("Đ", "D")
    decomposed = unicodedata.normalize("NFD", replaced)
    stripped = "".join(ch for ch in decomposed if unicodedata.category(ch) != "Mn")
    return unicodedata.normalize("NFC", stripped)


def tokenize_bm25(text: str) -> list[str]:
    """Tokenizer matching Spec 7.3.2: NFC, lowercase, hyphen/apostrophe kept, unaccented variants + bigrams."""
    if not text:
        return []
    norm = unicodedata.normalize("NFC", text).lower()
    norm = (
        norm.replace("’", "'")
        .replace("‘", "'")
        .replace("–", "-")
        .replace("—", "-")
        .replace("−", "-")
    )

    raw_tokens = _TOKEN_RE.findall(norm)
    filtered = [tok for tok in raw_tokens if tok not in STOPWORDS]
    if not filtered:
        return []

    emitted: list[str] = []
    unaccented_seq: list[str] = []

    for tok in filtered:
        emitted.append(tok)
        plain = strip_accents(tok)
        unaccented_seq.append(plain)
        if plain != tok:
            emitted.append(plain)

    # Adjacent bigrams (both original and accent-stripped when different)
    for i in range(len(filtered) - 1):
        bg = f"{filtered[i]}_{filtered[i + 1]}"
        emitted.append(bg)
        plain_bg = f"{unaccented_seq[i]}_{unaccented_seq[i + 1]}"
        if plain_bg != bg:
            emitted.append(plain_bg)

    return emitted


@dataclass(frozen=True, slots=True)
class _IndexedDoc:
    chunk: KnowledgeChunkRecord
    term_freqs: dict[str, int]
    length: int


@dataclass(frozen=True, slots=True)
class _Bm25Snapshot:
    revision: int
    docs: tuple[_IndexedDoc, ...]
    idf: dict[str, float]
    avgdl: float


def build_bm25_snapshot(
    revision: int,
    chunks: list[KnowledgeChunkRecord],
) -> _Bm25Snapshot:
    if not chunks:
        return _Bm25Snapshot(revision=revision, docs=(), idf={}, avgdl=1.0)

    indexed_docs: list[_IndexedDoc] = []
    df_counts: Counter[str] = Counter()
    total_len = 0

    for chunk in chunks:
        # Field weighting (Spec 7.3.2): context_header tokens counted 2x, body tokens 1x
        header_tokens = tokenize_bm25(chunk.context_header)
        body_tokens = tokenize_bm25(chunk.text)
        tf: Counter[str] = Counter()
        for t in header_tokens:
            tf[t] += 2
        for t in body_tokens:
            tf[t] += 1

        doc_len = sum(tf.values())
        total_len += doc_len
        for term in tf:
            df_counts[term] += 1

        indexed_docs.append(
            _IndexedDoc(
                chunk=chunk,
                term_freqs=dict(tf),
                length=max(1, doc_len),
            )
        )

    n_docs = len(indexed_docs)
    avgdl = total_len / n_docs if n_docs > 0 else 1.0
    idf: dict[str, float] = {}
    for term, df in df_counts.items():
        idf[term] = math.log(1.0 + (n_docs - df + 0.5) / (df + 0.5))

    return _Bm25Snapshot(
        revision=revision,
        docs=tuple(indexed_docs),
        idf=idf,
        avgdl=max(1.0, avgdl),
    )


def score_bm25_snapshot(
    snapshot: _Bm25Snapshot,
    query_text: str,
    *,
    part: int | None,
    limit: int,
    k1: float = 1.2,
    b: float = 0.75,
) -> list[ScoredChunk]:
    if not snapshot.docs:
        return []
    query_terms = list(dict.fromkeys(tokenize_bm25(query_text)))
    if not query_terms:
        return []

    scored: list[ScoredChunk] = []
    avgdl = snapshot.avgdl

    for doc in snapshot.docs:
        score = 0.0
        for term in query_terms:
            tf = doc.term_freqs.get(term, 0)
            if tf == 0:
                continue
            term_idf = snapshot.idf.get(term, 0.0)
            denom = tf + k1 * (1.0 - b + b * (doc.length / avgdl))
            score += term_idf * (tf * (k1 + 1.0)) / denom

        if score <= 0.0:
            continue
        # Part filter applied AFTER scoring without recomputing IDF (Spec 7.3.2)
        if part is not None and doc.chunk.part is not None and doc.chunk.part != part:
            continue
        scored.append(ScoredChunk(chunk=doc.chunk, score=score))

    scored.sort(key=lambda s: (s.score, -s.chunk.ordinal), reverse=True)
    return scored[:limit]


class InMemoryBm25Index:
    """In-memory Okapi BM25 index synchronized via knowledge_revision (Spec 7.3.2)."""

    def __init__(
        self,
        *,
        revision_loader: Callable[[], Awaitable[int]],
        chunks_loader: Callable[[], Awaitable[tuple[int, list[KnowledgeChunkRecord]]]],
        k1: float = 1.2,
        b: float = 0.75,
    ) -> None:
        self._revision_loader = revision_loader
        self._chunks_loader = chunks_loader
        self._k1 = k1
        self._b = b
        self._lock = asyncio.Lock()
        self._snapshot: _Bm25Snapshot = _Bm25Snapshot(revision=-1, docs=(), idf={}, avgdl=1.0)

    @property
    def current_revision(self) -> int:
        return self._snapshot.revision

    async def warm_up(self) -> None:
        async with self._lock:
            rev, chunks = await self._chunks_loader()
            self._snapshot = build_bm25_snapshot(rev, chunks)

    async def _ensure_fresh_snapshot(self) -> _Bm25Snapshot:
        db_rev = await self._revision_loader()
        snap = self._snapshot
        if snap.revision == db_rev:
            return snap

        async with self._lock:
            db_rev_locked = await self._revision_loader()
            if self._snapshot.revision != db_rev_locked:
                rev, chunks = await self._chunks_loader()
                # Atomic swap — in-flight readers holding old `snap` reference remain unaffected
                self._snapshot = build_bm25_snapshot(rev, chunks)
            return self._snapshot

    async def search_published(
        self,
        query_text: str,
        part: int | None,
        limit: int,
    ) -> list[ScoredChunk]:
        snap = await self._ensure_fresh_snapshot()
        return score_bm25_snapshot(
            snap,
            query_text,
            part=part,
            limit=limit,
            k1=self._k1,
            b=self._b,
        )
