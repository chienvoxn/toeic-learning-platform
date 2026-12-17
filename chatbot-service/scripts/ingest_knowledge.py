#!/usr/bin/env python3
"""Idempotent Markdown knowledge base chunker & atomic publisher (Spec 7.2)."""

from __future__ import annotations

import argparse
import asyncio
import hashlib
import json
import logging
import re
import sys
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

import yaml

# Ensure app package is importable when executed as `uv run python scripts/ingest_knowledge.py`
ROOT_DIR = Path(__file__).resolve().parents[1]
if str(ROOT_DIR) not in sys.path:
    sys.path.insert(0, str(ROOT_DIR))

from app.core.ports import EmbeddingPort  # noqa: E402
from app.data.db import create_engine_and_sessionmaker  # noqa: E402
from app.data.knowledge_repository import (  # noqa: E402
    ChunkDraft,
    SqlAlchemyKnowledgeRepository,
)
from app.main import build_ai_adapters  # noqa: E402
from app.settings import Settings  # noqa: E402

log = logging.getLogger(__name__)

_FRONT_MATTER_RE = re.compile(r"^---\s*\n(.*?)\n---\s*\n(.*)$", re.DOTALL)
_HEADING_RE = re.compile(r"^(#{2,3})\s+(.+?)\s*$")


@dataclass(frozen=True, slots=True)
class ParsedTipDocument:
    doc_id: str
    version: int
    part: int | None
    language: str
    title: str
    source: str
    license_name: str
    status: str
    reviewed_by: str | None
    body: str
    content_sha256: str


@dataclass(frozen=True, slots=True)
class RawSectionChunk:
    section: str
    context_header: str
    text: str
    token_count: int


def estimate_tokens(text: str) -> int:
    # Conservative subword token estimator (~3.2 chars/token for mixed Vietnamese/English)
    return max(1, round(len(text) / 3.2))


def parse_markdown_document(raw_content: str) -> ParsedTipDocument:
    normalized = raw_content.replace("\r\n", "\n")
    match = _FRONT_MATTER_RE.match(normalized)
    if not match:
        raise ValueError("Markdown file missing YAML front-matter block (--- ... ---)")

    fm_raw, body = match.group(1), match.group(2).strip()
    meta: Any = yaml.safe_load(fm_raw)
    if not isinstance(meta, dict):
        raise ValueError("YAML front-matter must parse to a mapping")

    doc_id = str(meta["doc_id"]).strip()
    version = int(meta["version"])
    raw_part = meta.get("part")
    part = int(raw_part) if raw_part is not None else None
    if part is not None and not (1 <= part <= 7):
        raise ValueError(f"Invalid part={part} in {doc_id}")

    status = str(meta.get("status", "DRAFT")).strip().upper()
    if status not in ("DRAFT", "PUBLISHED", "ARCHIVED"):
        raise ValueError(f"Invalid status={status} in {doc_id}")

    sha = hashlib.sha256(normalized.encode("utf-8")).hexdigest()
    return ParsedTipDocument(
        doc_id=doc_id,
        version=version,
        part=part,
        language=str(meta.get("language", "vi")).strip(),
        title=str(meta["title"]).strip(),
        source=str(meta["source"]).strip(),
        license_name=str(meta["license"]).strip(),
        status=status,
        reviewed_by=(str(meta["reviewed_by"]).strip() if meta.get("reviewed_by") else None),
        body=body,
        content_sha256=sha,
    )


def chunk_markdown_by_structure(
    doc: ParsedTipDocument,
    max_tokens_per_chunk: int = 500,
) -> list[RawSectionChunk]:
    """Splits Markdown by ## / ### headings with 1-paragraph overlap if > 500 tokens (Spec 7.2)."""
    lines = doc.body.splitlines()
    h2_current: str | None = None
    h3_current: str | None = None
    buffer: list[str] = []
    sections: list[tuple[str, str, str]] = []

    def flush_buffer() -> None:
        text = "\n".join(buffer).strip()
        buffer.clear()
        if not text:
            return
        if h2_current and h3_current:
            sec_name = h3_current
            header = f"{doc.title} › {h2_current} › {h3_current}"
        elif h2_current:
            sec_name = h2_current
            header = f"{doc.title} › {h2_current}"
        else:
            sec_name = "Tổng quan"
            header = f"{doc.title} › Tổng quan"
        sections.append((sec_name, header, text))

    for line in lines:
        hm = _HEADING_RE.match(line)
        if hm:
            flush_buffer()
            hashes, heading_text = hm.group(1), hm.group(2).strip()
            if hashes == "##":
                h2_current = heading_text
                h3_current = None
            else:
                h3_current = heading_text
        else:
            buffer.append(line)
    flush_buffer()

    chunks: list[RawSectionChunk] = []
    for sec_name, header, text in sections:
        tok_count = estimate_tokens(text)
        if tok_count <= max_tokens_per_chunk:
            chunks.append(
                RawSectionChunk(
                    section=sec_name,
                    context_header=header,
                    text=text,
                    token_count=tok_count,
                )
            )
            continue

        # Split long section by paragraph with 1-paragraph overlap (Spec 7.2 step 2)
        paragraphs = [p.strip() for p in re.split(r"\n\s*\n", text) if p.strip()]
        current_paras: list[str] = []
        current_tokens = 0
        for para in paragraphs:
            p_tokens = estimate_tokens(para)
            if current_paras and current_tokens + p_tokens > max_tokens_per_chunk:
                merged = "\n\n".join(current_paras)
                chunks.append(
                    RawSectionChunk(
                        section=sec_name,
                        context_header=header,
                        text=merged,
                        token_count=estimate_tokens(merged),
                    )
                )
                overlap_para = current_paras[-1]
                current_paras = [overlap_para, para]
                current_tokens = estimate_tokens(overlap_para) + p_tokens
            else:
                current_paras.append(para)
                current_tokens += p_tokens

        if current_paras:
            merged = "\n\n".join(current_paras)
            chunks.append(
                RawSectionChunk(
                    section=sec_name,
                    context_header=header,
                    text=merged,
                    token_count=estimate_tokens(merged),
                )
            )

    return chunks


async def ingest_directory(
    *,
    tips_dir: Path,
    repo: SqlAlchemyKnowledgeRepository,
    embedder: EmbeddingPort,
) -> dict[str, int]:
    md_files = sorted(tips_dir.rglob("*.md"))
    ingested = 0
    skipped = 0

    for md_path in md_files:
        doc = parse_markdown_document(md_path.read_text(encoding="utf-8"))
        raw_chunks = chunk_markdown_by_structure(doc)
        if not raw_chunks:
            continue

        # Prepend context_header when embedding (Spec 7.2 step 3)
        embed_inputs = [f"{ch.context_header}\n{ch.text}" for ch in raw_chunks]
        vectors = await embedder.embed_documents(embed_inputs)

        drafts = [
            ChunkDraft(
                ordinal=idx,
                section=ch.section,
                context_header=ch.context_header,
                part=doc.part,
                text=ch.text,
                token_count=ch.token_count,
                embedding=vec,
            )
            for idx, (ch, vec) in enumerate(zip(raw_chunks, vectors, strict=True))
        ]

        changed = await repo.ingest_document(
            doc_id=doc.doc_id,
            version=doc.version,
            title=doc.title,
            part=doc.part,
            language=doc.language,
            source=doc.source,
            license_name=doc.license_name,
            content_sha256=doc.content_sha256,
            target_status=doc.status,
            reviewed_by=doc.reviewed_by,
            embedding_model=embedder.model_name,
            chunks=drafts,
            now=datetime.now(UTC),
        )
        if changed:
            ingested += 1
        else:
            skipped += 1

    return {"files": len(md_files), "ingested": ingested, "skipped": skipped}


async def _async_main(tips_dir: Path) -> None:
    settings = Settings()
    engine, session_factory = create_engine_and_sessionmaker(settings.chatbot_db_url)
    try:
        repo = SqlAlchemyKnowledgeRepository(session_factory)
        _, embedder = build_ai_adapters(settings)
        summary = await ingest_directory(
            tips_dir=tips_dir,
            repo=repo,
            embedder=embedder,
        )
        rev = await repo.get_current_revision()
        print(
            json.dumps(
                {
                    "event": "knowledge_ingest_completed",
                    "embeddingModel": embedder.model_name,
                    "knowledgeRevision": rev,
                    **summary,
                }
            )
        )
    finally:
        await engine.dispose()


def main() -> None:
    parser = argparse.ArgumentParser(description="Ingest TOEIC Markdown knowledge into pgvector")
    parser.add_argument(
        "--dir",
        type=Path,
        default=ROOT_DIR / "knowledge",
        help="Path to the knowledge root or a topic directory",
    )
    args = parser.parse_args()
    asyncio.run(_async_main(args.dir))


if __name__ == "__main__":
    main()
