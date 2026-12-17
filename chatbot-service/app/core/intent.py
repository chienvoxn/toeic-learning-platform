from __future__ import annotations

import re

from app.core.models import Intent, IntentClassification, MessageRecord
from app.core.policy import looks_like_exam_solving, normalize_lookup_word
from app.core.ports import LlmPort

_WORD_SPLIT_RE = re.compile(r"[^\wÀ-ỹ']+", re.UNICODE)

_GREET_PHRASES_VI = {
    "xin chào",
    "chào",
    "chào bạn",
    "chào bot",
    "chào trợ lý",
    "alo",
    "hi bạn",
    "hello bạn",
}
_GREET_WORDS_EN = {
    "hi",
    "hello",
    "hey",
    "greetings",
    "good morning",
    "good afternoon",
    "good evening",
}
_THANKS_PHRASES = {
    "cảm ơn",
    "cám ơn",
    "cảm ơn bạn",
    "cám ơn bạn",
    "cảm ơn nhiều",
    "cảm ơn nhé",
    "thanks",
    "thank you",
    "thank you so much",
    "tks",
}
_BYE_PHRASES = {
    "tạm biệt",
    "tạm biệt nhé",
    "chào tạm biệt",
    "hẹn gặp lại",
    "bye",
    "goodbye",
    "see you",
    "bye bye",
}
_GREET_ALLOWED_TOKENS = {
    "xin",
    "chào",
    "bạn",
    "bot",
    "trợ",
    "lý",
    "nhé",
    "nha",
    "ạ",
    "ơi",
    "hi",
    "hello",
    "hey",
    "good",
    "morning",
    "afternoon",
    "evening",
    "cảm",
    "cám",
    "ơn",
    "nhiều",
    "thanks",
    "thank",
    "you",
    "tks",
    "tạm",
    "biệt",
    "hẹn",
    "gặp",
    "lại",
    "bye",
    "goodbye",
    "see",
}

_CAPABILITY_PATTERNS = re.compile(
    r"^(?:bạn\s+(?:làm|giúp|hỗ\s*trợ)\s+được\s+(?:những\s+)?gì|"
    r"bạn\s+có\s+(?:thể\s+làm\s+gì|chức\s+năng\s+gì|tính\s+năng\s+gì)|"
    r"trợ\s+lý\s+(?:làm|giúp)\s+được\s+gì|"
    r"help|what\s+can\s+you\s+do|capabilities)[\?\!\.\s]*$",
    re.IGNORECASE,
)


def detect_greeting_kind(message: str) -> tuple[str, str] | None:
    """Rule-based greeting/thanks/goodbye detector (<= 6 words, zero LLM calls)."""
    cleaned = re.sub(r"[\!\?\.\,\;\:\~\…]+", " ", message).strip().lower()
    cleaned = " ".join(cleaned.split())
    if not cleaned:
        return None
    words = [w for w in _WORD_SPLIT_RE.split(cleaned) if w]
    if not words or len(words) > 6:
        return None

    if not all(w in _GREET_ALLOWED_TOKENS for w in words):
        return None

    is_en = all(w.isascii() for w in words) and any(
        w in {"hi", "hello", "hey", "thanks", "thank", "bye", "goodbye", "good"} for w in words
    )
    lang = "en" if is_en else "vi"

    if cleaned in _THANKS_PHRASES or any(w in {"ơn", "thanks", "thank", "tks"} for w in words):
        return ("thanks", lang)
    if cleaned in _BYE_PHRASES or any(w in {"biệt", "bye", "goodbye"} for w in words):
        return ("goodbye", lang)
    if (
        cleaned in _GREET_PHRASES_VI
        or cleaned in _GREET_WORDS_EN
        or any(w in {"chào", "hi", "hello", "hey"} for w in words)
    ):
        return ("greet", lang)
    return None


def detect_capabilities_rule(message: str) -> str | None:
    cleaned = message.strip()
    if _CAPABILITY_PATTERNS.match(cleaned):
        return "en" if cleaned.isascii() and " b" not in cleaned.lower() else "vi"
    return None


class IntentRouter:
    CONFIDENCE_THRESHOLD = 0.6

    def __init__(self, llm: LlmPort) -> None:
        self._llm = llm

    async def route(
        self,
        message: str,
        history: list[MessageRecord],
    ) -> tuple[IntentClassification, str | None]:
        """Returns (IntentClassification, greeting_kind_if_greeting)."""
        greet = detect_greeting_kind(message)
        if greet is not None:
            kind, lang = greet
            return (
                IntentClassification(
                    intent=Intent.GREETING,
                    confidence=1.0,
                    language=lang,
                    used_llm=False,
                ),
                kind,
            )

        cap_lang = detect_capabilities_rule(message)
        if cap_lang is not None:
            return (
                IntentClassification(
                    intent=Intent.CAPABILITIES,
                    confidence=1.0,
                    language=cap_lang,
                    used_llm=False,
                ),
                None,
            )

        if looks_like_exam_solving(message):
            part_match = re.search(r"\bpart\s*([1-7])\b", message, re.IGNORECASE)
            part_num = int(part_match.group(1)) if part_match else None
            return (
                IntentClassification(
                    intent=Intent.EXAM_SOLVING,
                    confidence=1.0,
                    language="vi",
                    part=part_num,
                    used_llm=False,
                ),
                None,
            )

        classified = await self._llm.classify_intent(message, history)

        # Sanitize untrusted LLM fields (Spec 5 rule 4)
        valid_part = (
            classified.part
            if isinstance(classified.part, int) and 1 <= classified.part <= 7
            else None
        )
        valid_word = normalize_lookup_word(classified.word)
        search_q = (classified.search_query or message).strip()[:300]

        if classified.confidence < self.CONFIDENCE_THRESHOLD:
            return (
                IntentClassification(
                    intent=Intent.CLARIFY,
                    confidence=classified.confidence,
                    language=classified.language,
                    input_tokens=classified.input_tokens,
                    output_tokens=classified.output_tokens,
                    used_llm=True,
                ),
                None,
            )

        if classified.intent == Intent.VOCABULARY and valid_word is None:
            return (
                IntentClassification(
                    intent=Intent.CLARIFY,
                    confidence=classified.confidence,
                    language=classified.language,
                    input_tokens=classified.input_tokens,
                    output_tokens=classified.output_tokens,
                    used_llm=True,
                ),
                None,
            )

        return (
            IntentClassification(
                intent=classified.intent,
                confidence=classified.confidence,
                language=classified.language or "vi",
                word=valid_word,
                part=valid_part,
                search_query=search_q,
                input_tokens=classified.input_tokens,
                output_tokens=classified.output_tokens,
                used_llm=True,
            ),
            None,
        )
