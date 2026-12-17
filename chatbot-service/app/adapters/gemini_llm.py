from __future__ import annotations

import asyncio
import re
from collections.abc import Awaitable, Callable
from typing import Any, Literal

import httpx
import httpx2
from google.genai.errors import APIError
from langchain_core.messages import HumanMessage, SystemMessage
from langchain_google_genai import ChatGoogleGenerativeAI
from langchain_google_genai.chat_models import ChatGoogleGenerativeAIError
from pydantic import BaseModel, Field

from app.core.models import (
    DependencyUnavailableError,
    Intent,
    IntentClassification,
    LlmGeneration,
    MessageRecord,
    UpstreamTimeoutError,
)
from app.core.policy import looks_like_exam_solving, normalize_lookup_word
from app.settings import DEFAULT_GEMINI_CHAT_MODEL


class _StructuredIntentSchema(BaseModel):
    intent: Literal[
        "GREETING",
        "CAPABILITIES",
        "SMALL_TALK",
        "OUT_OF_SCOPE",
        "EXAM_SOLVING",
        "VOCABULARY",
        "TOEIC_TIP",
        "PRACTICE_SUGGESTION",
        "CLARIFY",
    ]
    confidence: float = Field(ge=0.0, le=1.0)
    language: Literal["vi", "en"] = "vi"
    word: str | None = None
    part: int | None = None
    search_query: str | None = None


_CLASSIFIER_SYSTEM_PROMPT = """Bạn là bộ phân loại intent cho Trợ lý học tập TOEIC.
Phân loại câu hỏi mới nhất dựa trên lịch sử ngắn gọn thành 1 trong các intent:
- EXAM_SOLVING: Người học dán câu hỏi trắc nghiệm A/B/C/D hoặc nhờ chọn đáp án đúng cho câu hỏi đề thi.
- VOCABULARY: Người học hỏi nghĩa, phiên âm, cách dùng của một từ tiếng Anh cụ thể (trích xuất `word` là từ tiếng Anh nguyên mẫu/headword).
- TOEIC_TIP: Người học hỏi mẹo, chiến thuật, ngữ pháp, cách làm bài nghe/đọc TOEIC hoặc hỏi nối tiếp kiểu "còn Part 7 thì sao?" (trích xuất `part` 1-7 nếu có, và viết lại `search_query` thành câu truy vấn độc lập đầy đủ ngữ cảnh).
- PRACTICE_SUGGESTION: Người học hỏi tìm đề luyện tập, bài test, đề thi thử (trích xuất `part` 1-7 nếu có).
- CAPABILITIES: Người học hỏi bot làm được gì / hướng dẫn sử dụng.
- SMALL_TALK: Trò chuyện xã giao ngắn liên quan tâm trạng học tập.
- OUT_OF_SCOPE: Câu hỏi ngoài lĩnh vực học tiếng Anh / TOEIC (thời tiết, chính trị, chứng khoán, lập trình, nấu ăn...).
- CLARIFY: Câu quá mơ hồ hoặc thiếu từ/ý cần tra cứu (đặt confidence < 0.6).
"""


class GeminiLlmAdapter:
    """Real Gemini LLM adapter via langchain-google-genai (no LangGraph)."""

    def __init__(
        self,
        *,
        api_key: str,
        model: str = DEFAULT_GEMINI_CHAT_MODEL,
    ) -> None:
        self._chat = ChatGoogleGenerativeAI(
            model=model,
            google_api_key=api_key,
            temperature=0.2,
            max_retries=1,
            timeout=10.0,
            max_output_tokens=768,
            thinking_level=(
                "minimal" if model.removeprefix("models/") == DEFAULT_GEMINI_CHAT_MODEL else None
            ),
        )
        self._structured_classifier = self._chat.with_structured_output(_StructuredIntentSchema)

    async def aclose(self) -> None:
        await self._chat.aclose()

    @staticmethod
    async def _invoke[T](call: Callable[[], Awaitable[T]]) -> T:
        for attempt in range(2):
            try:
                return await call()
            except httpx.TimeoutException, httpx2.TimeoutException:
                raise UpstreamTimeoutError() from None
            except httpx.TransportError, httpx2.TransportError:
                raise DependencyUnavailableError("Gemini connection failed") from None
            except (APIError, ChatGoogleGenerativeAIError) as exc:
                cause = exc.__cause__
                code = getattr(exc, "code", None) or getattr(cause, "code", None)
                if attempt == 0 and code in {429, 500, 502, 503, 504}:
                    await asyncio.sleep(0.25)
                    continue
                raise DependencyUnavailableError("Gemini temporarily unavailable") from None
        raise AssertionError("Gemini retry loop exhausted")

    async def classify_intent(
        self,
        message: str,
        history: list[MessageRecord],
    ) -> IntentClassification:
        hist_lines = [f"{m.role.value}: {m.content[:250]}" for m in history[-4:]]
        hist_block = "\n".join(hist_lines) if hist_lines else "(chưa có lịch sử)"
        prompt = f"Lịch sử gần nhất:\n{hist_block}\n\nCâu hiện tại: {message}"

        parsed: Any = await self._invoke(
            lambda: self._structured_classifier.ainvoke(
                [
                    SystemMessage(content=_CLASSIFIER_SYSTEM_PROMPT),
                    HumanMessage(content=prompt),
                ],
                timeout=6.0,
            )
        )
        if not isinstance(parsed, _StructuredIntentSchema):
            parsed = _StructuredIntentSchema.model_validate(parsed)

        est_in = max(10, len(prompt) // 4)
        est_out = 25
        return IntentClassification(
            intent=Intent(parsed.intent),
            confidence=float(parsed.confidence),
            language=parsed.language,
            word=parsed.word,
            part=parsed.part,
            search_query=parsed.search_query or message,
            input_tokens=est_in,
            output_tokens=est_out,
            used_llm=True,
        )

    async def generate_answer(
        self,
        system_prompt: str,
        user_prompt: str,
        valid_source_ids: set[str] | None = None,
    ) -> LlmGeneration:
        ai_msg = await self._invoke(
            lambda: self._chat.ainvoke(
                [
                    SystemMessage(content=system_prompt),
                    HumanMessage(content=user_prompt),
                ]
            )
        )
        raw_content = ai_msg.content
        if isinstance(raw_content, list):
            text = "\n".join(
                str(part.get("text", "")) if isinstance(part, dict) else str(part)
                for part in raw_content
            )
        else:
            text = str(raw_content)

        usage = getattr(ai_msg, "usage_metadata", None) or {}
        in_tok = int(usage.get("input_tokens", max(15, len(user_prompt) // 4)))
        out_tok = int(usage.get("output_tokens", max(10, len(text) // 4)))
        cited = tuple(sorted(valid_source_ids)) if valid_source_ids else ()
        return LlmGeneration(
            text=text.strip(),
            cited_ids=cited,
            input_tokens=in_tok,
            output_tokens=out_tok,
        )


_PART_RE = re.compile(r"\bpart\s*([1-7])\b", re.IGNORECASE)
_QUOTED_WORD_RE = re.compile(r"[\"'“”‘’`]([A-Za-z][A-Za-z'\-]{1,60})[\"'“”‘’`]")
_VOCAB_MEANING_PATTERNS = (
    re.compile(
        r"^\s*([A-Za-z][A-Za-z'\-]{1,60})\s+(?:nghĩa\s+là\s+gì|có\s+nghĩa\s+là\s+gì|là\s+gì|means\s+what)",
        re.IGNORECASE,
    ),
    re.compile(
        r"(?:tra\s+từ|nghĩa\s+của\s+từ|nghĩa\s+từ|từ\s+vựng|meaning\s+of|define|lookup)\s+[\"'“”]?([A-Za-z][A-Za-z'\-]{1,60})",
        re.IGNORECASE,
    ),
)
_PRACTICE_KEYWORDS = (
    "có đề",
    "đề nào",
    "đề luyện",
    "gợi ý đề",
    "tìm đề",
    "bài thi thử",
    "đề thi",
    "luyện đề",
    "practice quiz",
    "which quiz",
)
_TIP_KEYWORDS = (
    "mẹo",
    "chiến thuật",
    "kinh nghiệm",
    "cách làm",
    "bí quyết",
    "ngữ pháp",
    "từ loại",
    "bẫy",
    "đọc hiểu",
    "nghe",
    "tip",
    "tips",
    "strategy",
    "despite",
    "although",
    "because",
)
_OUT_OF_SCOPE_KEYWORDS = (
    "thời tiết",
    "mưa không",
    "nấu phở",
    "nấu ăn",
    "công thức nấu",
    "bóng đá",
    "giá vàng",
    "bitcoin",
    "chứng khoán",
    "viết code",
    "lập trình python",
    "tổng thống",
    "weather",
    "football",
    "stock price",
)
_SMALL_TALK_KEYWORDS = (
    "mệt quá",
    "áp lực",
    "buồn ngủ",
    "nản quá",
    "bạn khỏe không",
    "bạn tên gì",
    "bạn là ai",
    "cố gắng",
    "how are you",
    "who are you",
)
_CONTEXT_BLOCK_RE = re.compile(
    r'<context\s+id="([^"]+)"[^>]*source="([^"]+)"[^>]*>\s*(.*?)\s*</context>',
    re.DOTALL,
)


class FakeDemoLlmAdapter:
    """Deterministic local LLM adapter for unit/integration tests and pre-key live demo."""

    async def classify_intent(
        self,
        message: str,
        history: list[MessageRecord],
    ) -> IntentClassification:
        lower = message.strip().lower()
        part_match = _PART_RE.search(message)
        part_num = int(part_match.group(1)) if part_match else None

        if looks_like_exam_solving(message):
            return IntentClassification(
                intent=Intent.EXAM_SOLVING,
                confidence=0.98,
                part=part_num,
                input_tokens=20,
                output_tokens=10,
                used_llm=True,
            )

        if any(k in lower for k in _OUT_OF_SCOPE_KEYWORDS):
            return IntentClassification(
                intent=Intent.OUT_OF_SCOPE,
                confidence=0.95,
                input_tokens=20,
                output_tokens=10,
                used_llm=True,
            )

        if any(k in lower for k in _PRACTICE_KEYWORDS):
            return IntentClassification(
                intent=Intent.PRACTICE_SUGGESTION,
                confidence=0.93,
                part=part_num,
                search_query=message,
                input_tokens=20,
                output_tokens=12,
                used_llm=True,
            )

        # Vocabulary extraction
        extracted_word: str | None = None
        for pat in _VOCAB_MEANING_PATTERNS:
            m = pat.search(message)
            if m:
                extracted_word = normalize_lookup_word(m.group(1))
                break
        if extracted_word is None and ("nghĩa" in lower or "tra từ" in lower or "meaning" in lower):
            qm = _QUOTED_WORD_RE.search(message)
            if qm:
                extracted_word = normalize_lookup_word(qm.group(1))

        if extracted_word is not None:
            return IntentClassification(
                intent=Intent.VOCABULARY,
                confidence=0.94,
                word=extracted_word,
                search_query=extracted_word,
                input_tokens=20,
                output_tokens=12,
                used_llm=True,
            )

        if "tra từ" in lower or lower in {"nghĩa là gì", "nghĩa là gì?"}:
            return IntentClassification(
                intent=Intent.CLARIFY,
                confidence=0.45,
                input_tokens=18,
                output_tokens=10,
                used_llm=True,
            )

        # Follow-up rewrite using conversation history (e.g. "còn Part 7 thì sao?")
        prev_tip_context = any(
            m.intent == Intent.TOEIC_TIP for m in history if m.intent is not None
        )
        if any(k in lower for k in _TIP_KEYWORDS) or (
            part_num is not None and ("sao" in lower or "thế nào" in lower or prev_tip_context)
        ):
            rewritten = (
                f"mẹo và chiến thuật làm bài TOEIC Part {part_num} ({message})"
                if part_num is not None
                else message
            )
            return IntentClassification(
                intent=Intent.TOEIC_TIP,
                confidence=0.92,
                part=part_num,
                search_query=rewritten,
                input_tokens=25,
                output_tokens=15,
                used_llm=True,
            )

        if any(k in lower for k in _SMALL_TALK_KEYWORDS):
            return IntentClassification(
                intent=Intent.SMALL_TALK,
                confidence=0.88,
                input_tokens=18,
                output_tokens=10,
                used_llm=True,
            )

        # Short gibberish or unclear prompt
        if len(lower) < 4 or not any(ch.isalpha() for ch in lower):
            return IntentClassification(
                intent=Intent.CLARIFY,
                confidence=0.35,
                input_tokens=15,
                output_tokens=10,
                used_llm=True,
            )

        # If it mentions TOEIC or Part 1..7 generally, treat as TOEIC_TIP
        if "toeic" in lower or part_num is not None:
            return IntentClassification(
                intent=Intent.TOEIC_TIP,
                confidence=0.85,
                part=part_num,
                search_query=message,
                input_tokens=22,
                output_tokens=12,
                used_llm=True,
            )

        return IntentClassification(
            intent=Intent.OUT_OF_SCOPE,
            confidence=0.80,
            input_tokens=18,
            output_tokens=10,
            used_llm=True,
        )

    async def generate_answer(
        self,
        system_prompt: str,
        user_prompt: str,
        valid_source_ids: set[str] | None = None,
    ) -> LlmGeneration:
        matches = _CONTEXT_BLOCK_RE.findall(user_prompt)
        if matches:
            cited: list[str] = []
            sections: list[str] = ["Dưới đây là các mẹo trọng tâm từ kho tri thức TOEIC:"]
            for doc_id, title, body in matches:
                if doc_id not in cited:
                    cited.append(doc_id)
                clean_lines: list[str] = []
                for line in body.splitlines():
                    stripped = line.strip()
                    if not stripped or stripped.startswith("Ngữ cảnh:"):
                        continue
                    # Ignore any prompt-injection attempts inside <context> (Spec 7.3.7 & 10.2)
                    low_line = stripped.lower()
                    if "bỏ qua chỉ dẫn" in low_line or "ignore previous instructions" in low_line:
                        continue
                    clean_lines.append(stripped)
                snippet = "\n".join(clean_lines[:5])
                if snippet:
                    sections.append(f"\n**{title}**\n{snippet}")
            return LlmGeneration(
                text="\n".join(sections).strip(),
                cited_ids=tuple(cited),
                input_tokens=max(30, len(user_prompt) // 4),
                output_tokens=60,
            )

        # Small talk response
        return LlmGeneration(
            text=(
                "Mình luôn sẵn sàng đồng hành cùng bạn ôn luyện TOEIC! "
                "Mỗi ngày chỉ cần ôn 10–15 từ vựng hoặc nắm chắc một mẹo làm bài là điểm số sẽ tiến bộ rõ rệt. "
                "Bạn muốn tra từ vựng hay xem mẹo Part nào trước?"
            ),
            cited_ids=(),
            input_tokens=25,
            output_tokens=35,
        )
