from __future__ import annotations

import hashlib
import math

from langchain_google_genai import GoogleGenerativeAIEmbeddings
from pydantic import SecretStr

from app.adapters.bm25_index import tokenize_bm25


def l2_normalize(vec: list[float]) -> list[float]:
    norm = math.sqrt(sum(v * v for v in vec))
    if norm <= 1e-12:
        out = [0.0] * len(vec)
        if out:
            out[0] = 1.0
        return out
    return [v / norm for v in vec]


class GeminiEmbeddingAdapter:
    """Real Gemini embedding adapter via langchain-google-genai (L2-normalized)."""

    def __init__(
        self,
        *,
        api_key: str,
        model: str = "models/gemini-embedding-001",
        dimension: int = 768,
    ) -> None:
        self._model_name = model
        self._dimension = dimension
        self._doc_embedder = GoogleGenerativeAIEmbeddings(
            model=model,
            api_key=SecretStr(api_key),
            task_type="retrieval_document",
            output_dimensionality=dimension,
        )
        self._query_embedder = GoogleGenerativeAIEmbeddings(
            model=model,
            api_key=SecretStr(api_key),
            task_type="retrieval_query",
            output_dimensionality=dimension,
        )

    @property
    def model_name(self) -> str:
        return self._model_name

    @property
    def dimension(self) -> int:
        return self._dimension

    async def embed_documents(self, texts: list[str]) -> list[list[float]]:
        vectors = await self._doc_embedder.aembed_documents(
            texts, output_dimensionality=self._dimension
        )
        return [l2_normalize(list(v)[: self._dimension]) for v in vectors]

    async def embed_query(self, text: str) -> list[float]:
        vec = await self._query_embedder.aembed_query(text, output_dimensionality=self._dimension)
        return l2_normalize(list(vec)[: self._dimension])


class FakeFeatureHashEmbeddingAdapter:
    """Deterministic local 768-D L2-normalized embedding adapter for tests & no-key demo fallback."""

    def __init__(self, dimension: int = 768) -> None:
        self._dimension = dimension

    @property
    def model_name(self) -> str:
        return f"fake-feature-hash-{self._dimension}"

    @property
    def dimension(self) -> int:
        return self._dimension

    def _encode_one(self, text: str) -> list[float]:
        vec = [0.0] * self._dimension
        tokens = tokenize_bm25(text)
        if not tokens:
            digest = hashlib.sha256(text.encode("utf-8")).digest()
            idx = int.from_bytes(digest[:4], "big") % self._dimension
            vec[idx] = 1.0
            return vec

        for tok in tokens:
            digest = hashlib.blake2b(tok.encode("utf-8"), digest_size=8).digest()
            idx = int.from_bytes(digest[:4], "big") % self._dimension
            sign = 1.0 if (digest[4] & 1) == 0 else -1.0
            weight = 1.5 if "_" in tok else 1.0
            vec[idx] += sign * weight
        return l2_normalize(vec)

    async def embed_documents(self, texts: list[str]) -> list[list[float]]:
        return [self._encode_one(t) for t in texts]

    async def embed_query(self, text: str) -> list[float]:
        return self._encode_one(text)
