from pathlib import Path
from uuid import NAMESPACE_URL, uuid5

import pytest

from app.adapters.bm25_index import build_bm25_snapshot, score_bm25_snapshot
from app.core.models import KnowledgeChunkRecord
from scripts.ingest_knowledge import (
    chunk_markdown_by_structure,
    parse_markdown_document,
)

KNOWLEDGE_ROOT = Path(__file__).resolve().parents[2] / "knowledge"


@pytest.fixture(scope="module")
def corpus() -> list[KnowledgeChunkRecord]:
    records = []
    seen_docs = set()
    for path in sorted(KNOWLEDGE_ROOT.rglob("*.md")):
        doc = parse_markdown_document(path.read_text(encoding="utf-8"))
        assert doc.doc_id not in seen_docs
        seen_docs.add(doc.doc_id)
        chunks = chunk_markdown_by_structure(doc)
        assert chunks
        if doc.status != "PUBLISHED":
            continue
        for ordinal, chunk in enumerate(chunks):
            assert chunk.token_count <= 500, (path, chunk.section)
            records.append(
                KnowledgeChunkRecord(
                    chunk_id=uuid5(NAMESPACE_URL, f"{doc.doc_id}/{doc.version}/{ordinal}"),
                    doc_id=doc.doc_id,
                    doc_title=doc.title,
                    version=doc.version,
                    ordinal=ordinal,
                    section=chunk.section,
                    context_header=chunk.context_header,
                    part=doc.part,
                    text=chunk.text,
                    token_count=chunk.token_count,
                )
            )
    return records


def test_corpus_includes_at_least_400_distinct_vocabulary_entries(
    corpus: list[KnowledgeChunkRecord],
) -> None:
    entries = {
        line.split("**")[1].casefold()
        for chunk in corpus
        if chunk.doc_id.startswith("vocabulary-")
        for line in chunk.text.splitlines()
        if line.startswith("- **")
    }
    assert len(entries) >= 400


@pytest.mark.parametrize(
    "query,part,expected_doc,evidence",
    [
        ("letterhead là gì trong thư văn phòng?", None, "vocabulary-office", "company letterhead"),
        ("waive the processing fee nghĩa là gì?", None, "vocabulary-finance", "miễn khoản phí"),
        ("probation period của nhân viên nghĩa là gì?", None, "vocabulary-hr", "thử việc"),
        ("redeem a coupon khi mua hàng là gì?", None, "vocabulary-marketing", "phiếu giảm giá"),
        ("layover trên hành trình bay nghĩa là gì?", None, "vocabulary-travel", "chờ nối chuyến"),
        (
            "supplier lead time nghĩa là gì trong kho?",
            None,
            "vocabulary-logistics",
            "thời gian từ đặt tới nhận",
        ),
        ("annual deductible trong bảo hiểm là gì?", None, "vocabulary-health", "mức tự trả"),
        ("install the latest patch là gì?", None, "vocabulary-it", "bản vá"),
        ("approve the meeting minutes nghĩa là gì?", None, "vocabulary-meetings", "biên bản"),
        ("breach of contract nghĩa là gì?", None, "vocabulary-legal", "vi phạm hợp đồng"),
        ("return the security deposit nghĩa là gì?", None, "vocabulary-property", "tiền cọc"),
        ("future perfect dùng will have + V3?", 5, "grammar-tenses", "will have reconciled"),
        ("remember to lock khác remember locking?", 5, "grammar-core", "việc đã làm"),
        ("câu mô tả vật stacked beside the sink", 1, "part1-photographs-tips", "khay"),
        ("lời đề nghị Would you like me to call?", 2, "part2-question-response-tips", "chấp nhận"),
        (
            "Part 3 câu hỏi hành động tiếp theo call the technician",
            3,
            "part3-conversations-tips",
            "cam kết",
        ),
        ("Part 7 chèn câu these items", 7, "part7-reading-comprehension-tips", "hồi chỉ"),
        ("chia thời gian Reading 75 phút khi thi thử", None, "tips-full-test", "50 phút"),
    ],
)
def test_bm25_retrieves_expected_corpus_passage(
    corpus: list[KnowledgeChunkRecord],
    query: str,
    part: int | None,
    expected_doc: str,
    evidence: str,
) -> None:
    snapshot = build_bm25_snapshot(1, corpus)
    results = score_bm25_snapshot(snapshot, query, part=part, limit=4)
    assert any(
        hit.chunk.doc_id == expected_doc and evidence.casefold() in hit.chunk.text.casefold()
        for hit in results
    )
