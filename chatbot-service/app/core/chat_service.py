from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import time
from datetime import UTC, datetime, timedelta
from uuid import UUID

from app.core.intent import IntentRouter, detect_capabilities_rule, detect_greeting_kind
from app.core.models import (
    Actor,
    AnswerStatus,
    ChatDomainError,
    Conversation,
    DependencyUnavailableError,
    FeatureCapabilities,
    Intent,
    MessageRecord,
    NotFoundError,
    PaginatedList,
    SendMessageResult,
    SourceRef,
    SourceType,
    TurnInProgressError,
    UpstreamTimeoutError,
    WarningCode,
)
from app.core.policy import (
    ActorRateLimiter,
    looks_like_exam_solving,
    trim_history_to_budget,
    validate_conversation_title,
    validate_output_and_citations,
    validate_user_message,
)
from app.core.ports import (
    CatalogPort,
    ChatRepository,
    ClockPort,
    LlmPort,
    VocabularyPort,
)
from app.core.prompts import (
    SYSTEM_PROMPT_BASE,
    build_capabilities_response,
    build_exam_refusal_response,
    build_feature_disabled_response,
    build_rag_prompt,
    format_practice_quizzes_answer,
    format_vocabulary_card_answer,
    pick_greeting_response,
)
from app.core.retrieval import HybridKnowledgeRetriever
from app.core.timing import measure_stage, turn_timings

log = logging.getLogger(__name__)


class UtcClock:
    def now(self) -> datetime:
        return datetime.now(UTC)


def compute_payload_hash(conversation_id: UUID, trimmed_message: str) -> str:
    raw = f"{conversation_id}:{trimmed_message}".encode()
    return hashlib.sha256(raw).hexdigest()


class ChatApplicationService:
    def __init__(
        self,
        *,
        repo: ChatRepository,
        llm: LlmPort,
        vocab_port: VocabularyPort,
        catalog_port: CatalogPort,
        retriever: HybridKnowledgeRetriever,
        rate_limiter: ActorRateLimiter,
        clock: ClockPort | None = None,
        feature_vocab: bool = True,
        feature_tips: bool = True,
        feature_practice: bool = True,
        effective_llm_mode: str = "gemini",
        lease_seconds: int = 60,
        deadline_seconds: float = 25.0,
    ) -> None:
        self._repo = repo
        self._llm = llm
        self._router = IntentRouter(llm)
        self._vocab = vocab_port
        self._catalog = catalog_port
        self._retriever = retriever
        self._limiter = rate_limiter
        self._clock = clock or UtcClock()
        self._feature_vocab = feature_vocab
        self._feature_tips = feature_tips
        self._feature_practice = feature_practice
        self._effective_llm_mode = effective_llm_mode
        self._lease_seconds = lease_seconds
        self._deadline_seconds = deadline_seconds
        self._daily_tokens: dict[str, tuple[int, int, int]] = {}

    def get_capabilities(self) -> FeatureCapabilities:
        return FeatureCapabilities(
            vocabulary=self._feature_vocab,
            tips=self._feature_tips,
            practice=self._feature_practice,
            llm_mode=self._effective_llm_mode,
        )

    async def create_conversation(self, actor: Actor, title: str | None) -> Conversation:
        clean_title = validate_conversation_title(title)
        return await self._repo.create_conversation(actor.user_id, clean_title, self._clock.now())

    async def list_conversations(
        self, actor: Actor, cursor: str | None, limit: int = 20
    ) -> PaginatedList[Conversation]:
        return await self._repo.list_conversations(actor.user_id, cursor, limit)

    async def list_messages(
        self,
        actor: Actor,
        conversation_id: UUID,
        cursor: str | None,
        limit: int = 50,
    ) -> PaginatedList[MessageRecord]:
        return await self._repo.list_messages(actor.user_id, conversation_id, cursor, limit)

    async def delete_conversation(self, actor: Actor, conversation_id: UUID) -> None:
        deleted = await self._repo.soft_delete_conversation(
            actor.user_id, conversation_id, self._clock.now()
        )
        if not deleted:
            raise NotFoundError("Conversation not found")

    async def send_message(
        self,
        *,
        actor: Actor,
        conversation_id: UUID,
        client_message_id: UUID,
        raw_message: str,
        request_id: str = "",
    ) -> SendMessageResult:
        t0 = time.perf_counter()
        message = validate_user_message(raw_message)
        payload_hash = compute_payload_hash(conversation_id, message)

        self._limiter.acquire_concurrency(actor.user_id)
        turn_id: UUID | None = None
        timings: dict[str, float] = {}
        timing_token = turn_timings.set(timings)
        try:
            now = self._clock.now()
            lease_expires = now + timedelta(seconds=self._lease_seconds)

            # TX1: Ownership, idempotency, single-RUNNING guard
            with measure_stage("dbBeginMs"):
                outcome = await self._repo.begin_turn(
                    owner_id=actor.user_id,
                    conversation_id=conversation_id,
                    client_message_id=client_message_id,
                    payload_hash=payload_hash,
                    now=now,
                    lease_expires_at=lease_expires,
                    history_limit=4,
                )
            if outcome.cached_result is not None:
                return outcome.cached_result

            turn_id = outcome.turn_id
            assert turn_id is not None

            history = trim_history_to_budget(outcome.recent_messages, max_messages=4)

            # Check if rule-based (GREETING / CAPABILITIES / obvious EXAM_SOLVING) before charging LLM rate limit!
            is_rule_only = (
                detect_greeting_kind(message) is not None
                or detect_capabilities_rule(message) is not None
                or looks_like_exam_solving(message)
            )
            if not is_rule_only:
                self._limiter.check_and_record_llm(actor.user_id)

            execution_deadline = asyncio.get_running_loop().time() + self._deadline_seconds
            exec_result = await asyncio.wait_for(
                self._execute_turn_outside_tx(
                    actor=actor,
                    message=message,
                    history=history,
                    execution_deadline=execution_deadline,
                ),
                timeout=self._deadline_seconds,
            )

            # TX2: Write user + assistant messages if lease valid and conversation active
            with measure_stage("dbCompleteMs"):
                completed = await self._repo.complete_turn(
                    turn_id=turn_id,
                    conversation_id=conversation_id,
                    user_message=message,
                    intent=exec_result.intent,
                    status=exec_result.status,
                    answer=exec_result.answer,
                    sources=exec_result.sources,
                    warnings=exec_result.warnings,
                    llm_calls=exec_result.llm_calls,
                    input_tokens=exec_result.input_tokens,
                    output_tokens=exec_result.output_tokens,
                    now=self._clock.now(),
                )
            if completed is None:
                # Conversation was deleted mid-flight or lease expired and was superseded
                conv = await self._repo.get_conversation(actor.user_id, conversation_id)
                if conv is None:
                    raise NotFoundError("Conversation not found")
                raise TurnInProgressError("Turn lease expired before completion")

            self._record_daily_tokens(
                exec_result.llm_calls,
                exec_result.input_tokens,
                exec_result.output_tokens,
            )
            elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)
            log.info(
                json.dumps(
                    {
                        "event": "chat_turn_completed",
                        "requestId": request_id,
                        "turnId": str(turn_id),
                        "intent": completed.intent.value,
                        "status": completed.status.value,
                        "latencyMs": elapsed_ms,
                        "stageMs": timings,
                        "llmCalls": exec_result.llm_calls,
                        "inputTokens": exec_result.input_tokens,
                        "outputTokens": exec_result.output_tokens,
                    }
                )
            )
            return completed

        except TimeoutError as exc:
            if turn_id is not None:
                await self._repo.fail_turn(
                    turn_id=turn_id,
                    error_code="UPSTREAM_TIMEOUT",
                    now=self._clock.now(),
                )
            self._log_turn_error(request_id, turn_id, "UPSTREAM_TIMEOUT", t0)
            raise UpstreamTimeoutError() from exc
        except ChatDomainError as exc:
            if turn_id is not None:
                await self._repo.fail_turn(
                    turn_id=turn_id,
                    error_code=exc.code,
                    now=self._clock.now(),
                )
            self._log_turn_error(request_id, turn_id, exc.code, t0)
            raise
        except Exception as exc:
            if turn_id is not None:
                await self._repo.fail_turn(
                    turn_id=turn_id,
                    error_code="DEPENDENCY_UNAVAILABLE",
                    now=self._clock.now(),
                )
            self._log_turn_error(request_id, turn_id, "DEPENDENCY_UNAVAILABLE", t0)
            raise DependencyUnavailableError("Assistant service temporarily unavailable") from exc
        finally:
            turn_timings.reset(timing_token)
            self._limiter.release_concurrency(actor.user_id)

    def _record_daily_tokens(self, llm_calls: int, input_tokens: int, output_tokens: int) -> None:
        if llm_calls <= 0:
            return
        day_key = self._clock.now().strftime("%Y-%m-%d")
        prev_calls, prev_in, prev_out = self._daily_tokens.get(day_key, (0, 0, 0))
        totals = (
            prev_calls + llm_calls,
            prev_in + input_tokens,
            prev_out + output_tokens,
        )
        self._daily_tokens[day_key] = totals
        log.info(
            json.dumps(
                {
                    "event": "daily_token_usage",
                    "date": day_key,
                    "totalLlmCalls": totals[0],
                    "totalInputTokens": totals[1],
                    "totalOutputTokens": totals[2],
                }
            )
        )

    def _log_turn_error(self, request_id: str, turn_id: UUID | None, code: str, t0: float) -> None:
        elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)
        log.warning(
            json.dumps(
                {
                    "event": "chat_turn_failed",
                    "requestId": request_id,
                    "turnId": str(turn_id) if turn_id else None,
                    "errorCode": code,
                    "latencyMs": elapsed_ms,
                    "stageMs": turn_timings.get(),
                }
            )
        )

    async def _execute_turn_outside_tx(
        self,
        *,
        actor: Actor,
        message: str,
        history: list[MessageRecord],
        execution_deadline: float,
    ) -> _TurnExecutionOutput:
        intent_deadline = min(execution_deadline - 0.5, asyncio.get_running_loop().time() + 8)
        try:
            with measure_stage("guardrailAndIntentMs"):
                async with asyncio.timeout_at(intent_deadline):
                    classified, greeting_kind = await self._router.route(message, history)
        except TimeoutError, DependencyUnavailableError, UpstreamTimeoutError:
            return _TurnExecutionOutput(
                intent=Intent.CLARIFY,
                status=AnswerStatus.PARTIAL,
                answer=(
                    "Trợ lý đang phản hồi chậm. Bạn có thể thử gửi lại câu hỏi, "
                    "hoặc ôn theo từng phần TOEIC: luyện nhận diện từ loại ở Part 5 "
                    "và tìm từ khóa trong câu hỏi trước khi đọc bài Part 7."
                ),
                sources=(),
                warnings=(WarningCode.SOURCE_UNAVAILABLE,),
                llm_calls=1,
                input_tokens=0,
                output_tokens=0,
            )
        llm_calls = 1 if classified.used_llm else 0
        in_tokens = classified.input_tokens
        out_tokens = classified.output_tokens

        intent = classified.intent
        lang = classified.language

        # 1. GREETING (Rule-only, 0 LLM)
        if intent == Intent.GREETING:
            text = pick_greeting_response(greeting_kind or "greet", lang)
            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.ANSWERED,
                answer=text,
                sources=(),
                warnings=(),
                llm_calls=0,
                input_tokens=0,
                output_tokens=0,
            )

        # 2. CAPABILITIES (Template, 0 generation LLM)
        if intent == Intent.CAPABILITIES:
            text = build_capabilities_response(
                feature_vocab=self._feature_vocab,
                feature_tips=self._feature_tips,
                feature_practice=self._feature_practice,
                language=lang,
            )
            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.ANSWERED,
                answer=text,
                sources=(),
                warnings=(),
                llm_calls=llm_calls,
                input_tokens=in_tokens,
                output_tokens=out_tokens,
            )

        # 3. EXAM_SOLVING (Always REFUSED)
        if intent == Intent.EXAM_SOLVING:
            text = build_exam_refusal_response(
                part_hint=classified.part, tip_enabled=self._feature_tips
            )
            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.REFUSED,
                answer=text,
                sources=(),
                warnings=(),
                llm_calls=llm_calls,
                input_tokens=in_tokens,
                output_tokens=out_tokens,
            )

        # 4. OUT_OF_SCOPE (REFUSED politely with capabilities suggestion)
        if intent == Intent.OUT_OF_SCOPE:
            text = (
                "Xin lỗi, câu hỏi này nằm ngoài phạm vi hỗ trợ ôn luyện TOEIC của mình.\n\n"
                "Mình có thể giúp bạn **tra từ vựng TOEIC**, **xem mẹo làm bài Part 1–7**, hoặc **tìm đề luyện tập** đang mở!"
            )
            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.REFUSED,
                answer=text,
                sources=(),
                warnings=(),
                llm_calls=llm_calls,
                input_tokens=in_tokens,
                output_tokens=out_tokens,
            )

        # 5. CLARIFY
        if intent == Intent.CLARIFY:
            text = (
                "Mình chưa hiểu rõ câu hỏi của bạn. Bạn đang muốn:\n"
                '- **Tra nghĩa từ vựng** (ví dụ: *"considerable nghĩa là gì?"*),\n'
                '- **Xem mẹo làm bài** (ví dụ: *"Mẹo làm Part 5"*), hay\n'
                '- **Tìm đề luyện tập** (ví dụ: *"Có đề Part 3 nào để luyện?"*)?'
            )
            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.CLARIFICATION_REQUIRED,
                answer=text,
                sources=(),
                warnings=(),
                llm_calls=llm_calls,
                input_tokens=in_tokens,
                output_tokens=out_tokens,
            )

        # 6. SMALL_TALK
        if intent == Intent.SMALL_TALK:
            gen = await self._llm.generate_answer(
                system_prompt=SYSTEM_PROMPT_BASE,
                user_prompt=(
                    f"Người học trò chuyện ngắn: {message}\n"
                    "Hãy đáp lại thân thiện trong 1–2 câu và khéo léo gợi ý quay lại ôn từ vựng, mẹo làm bài hoặc đề luyện TOEIC."
                ),
            )
            clean_text, _, _ = validate_output_and_citations(gen.text, [], set())
            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.ANSWERED,
                answer=clean_text,
                sources=(),
                warnings=(),
                llm_calls=llm_calls + 1,
                input_tokens=in_tokens + gen.input_tokens,
                output_tokens=out_tokens + gen.output_tokens,
            )

        # 7. VOCABULARY (M2)
        if intent == Intent.VOCABULARY:
            if not self._feature_vocab:
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.PARTIAL,
                    answer=build_feature_disabled_response("Tra từ vựng TOEIC"),
                    sources=(),
                    warnings=(WarningCode.FEATURE_DISABLED,),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            if not actor.is_learner():
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.PARTIAL,
                    answer="Tra từ trong kho hiện chỉ dành cho tài khoản học viên.",
                    sources=(),
                    warnings=(WarningCode.LEARNER_ONLY,),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            assert classified.word is not None
            self._limiter.check_and_record_vocab(actor.user_id)
            lookup_res = await self._vocab.lookup(classified.word, actor.raw_bearer)

            if lookup_res.forbidden_non_learner:
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.PARTIAL,
                    answer="Tra từ trong kho hiện chỉ dành cho tài khoản học viên.",
                    sources=(),
                    warnings=(WarningCode.LEARNER_ONLY,),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            if lookup_res.unavailable:
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.PARTIAL,
                    answer=(
                        "Hiện dịch vụ kho từ vựng đang tạm thời không phản hồi nên mình chưa thể tra từ "
                        f"**{classified.word}**. Vui lòng thử lại sau ít phút."
                    ),
                    sources=(),
                    warnings=(WarningCode.SOURCE_UNAVAILABLE,),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            if lookup_res.not_found or lookup_res.invalid_word or lookup_res.card is None:
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.ANSWERED,
                    answer=(
                        f"Từ **{classified.word}** hiện **chưa có trong kho** thẻ từ vựng đã xuất bản của hệ thống."
                    ),
                    sources=(),
                    warnings=(),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            card = lookup_res.card
            card_id_str = str(card.card_id)
            deck_id_str = str(card.deck_id)
            formatted = format_vocabulary_card_answer(card)
            candidate_src = [
                SourceRef(
                    type=SourceType.VOCABULARY,
                    ref_id=card_id_str,
                    label=card.english_word,
                    deck_id=deck_id_str,
                )
            ]
            clean_text, valid_sources, cite_warnings = validate_output_and_citations(
                formatted,
                candidate_src,
                {card_id_str},
            )
            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.ANSWERED,
                answer=clean_text,
                sources=valid_sources,
                warnings=tuple(cite_warnings),
                llm_calls=llm_calls,
                input_tokens=in_tokens,
                output_tokens=out_tokens,
            )

        # 8. TOEIC_TIP (M2 Hybrid RAG)
        if intent == Intent.TOEIC_TIP:
            if not self._feature_tips:
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.PARTIAL,
                    answer=build_feature_disabled_response("Mẹo làm bài TOEIC"),
                    sources=(),
                    warnings=(WarningCode.FEATURE_DISABLED,),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            retrieval = await self._retriever.retrieve(
                search_query=classified.search_query or message,
                part=classified.part,
            )
            if retrieval.part_filter_relaxed:
                log.info(
                    json.dumps(
                        {
                            "event": "PART_FILTER_RELAXED",
                            "requestedPart": classified.part,
                        }
                    )
                )

            if retrieval.below_threshold or not retrieval.chunks:
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.ANSWERED,
                    answer="Hiện kho tri thức **chưa có mẹo cho nội dung này**. Bạn có thể thử hỏi mẹo tổng quan của Part 1–7 nhé!",
                    sources=(),
                    warnings=(),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            allowed_doc_ids = {ch.doc_id for ch in retrieval.chunks}
            doc_titles = {ch.doc_id: ch.doc_title for ch in retrieval.chunks}
            with measure_stage("promptBuildMs"):
                rag_prompt = build_rag_prompt(message, retrieval.chunks)
            try:
                # Reserve time for the local fallback before the outer turn timeout.
                with measure_stage("ragGenerationMs"):
                    async with asyncio.timeout_at(execution_deadline - 0.5):
                        gen = await self._llm.generate_answer(
                            system_prompt=SYSTEM_PROMPT_BASE,
                            user_prompt=rag_prompt,
                            valid_source_ids=allowed_doc_ids,
                        )
                        if not gen.text.strip():
                            raise DependencyUnavailableError("Empty Gemini response")
            except TimeoutError, DependencyUnavailableError, UpstreamTimeoutError:
                top = retrieval.chunks[0]
                source = SourceRef(
                    type=SourceType.KNOWLEDGE, ref_id=top.doc_id, label=top.doc_title
                )
                answer, sources, warnings = validate_output_and_citations(
                    "Trả lời nhanh từ kho kiến thức\n\n" + top.text[:1200],
                    [source],
                    allowed_doc_ids,
                )
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.PARTIAL,
                    answer=answer,
                    sources=sources,
                    warnings=tuple(warnings),
                    llm_calls=llm_calls + 1,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            with measure_stage("ragPostprocessMs"):
                # Build candidate sources: if LLM explicitly returned cited_ids, validate them against allowed_doc_ids
                if gen.cited_ids:
                    candidate_sources = [
                        SourceRef(
                            type=SourceType.KNOWLEDGE,
                            ref_id=cid,
                            label=doc_titles.get(cid, cid),
                        )
                        for cid in gen.cited_ids
                    ]
                else:
                    candidate_sources = [
                        SourceRef(
                            type=SourceType.KNOWLEDGE,
                            ref_id=ch.doc_id,
                            label=ch.doc_title,
                        )
                        for ch in retrieval.chunks
                    ]

                clean_text, valid_sources, cite_warnings = validate_output_and_citations(
                    gen.text,
                    candidate_sources,
                    allowed_doc_ids,
                )
                if not valid_sources:
                    # Ensure at least the top retrieved evidence document is cited
                    top = retrieval.chunks[0]
                    valid_sources = (
                        SourceRef(
                            type=SourceType.KNOWLEDGE,
                            ref_id=top.doc_id,
                            label=top.doc_title,
                        ),
                    )

            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.ANSWERED,
                answer=clean_text,
                sources=valid_sources,
                warnings=tuple(cite_warnings),
                llm_calls=llm_calls + 1,
                input_tokens=in_tokens + gen.input_tokens,
                output_tokens=out_tokens + gen.output_tokens,
            )

        # 9. PRACTICE_SUGGESTION (M2 Catalog)
        if intent == Intent.PRACTICE_SUGGESTION:
            if not self._feature_practice:
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.PARTIAL,
                    answer=build_feature_disabled_response("Gợi ý đề luyện tập"),
                    sources=(),
                    warnings=(WarningCode.FEATURE_DISABLED,),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            cat_res = await self._catalog.list_published(actor.raw_bearer)
            if cat_res.unavailable:
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.PARTIAL,
                    answer="Hiện dịch vụ kho đề thi đang tạm thời gián đoạn nên mình chưa lấy được danh sách đề luyện.",
                    sources=(),
                    warnings=(WarningCode.SOURCE_UNAVAILABLE,),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            filtered = (
                [q for q in cat_res.quizzes if q.part == classified.part]
                if classified.part is not None
                else list(cat_res.quizzes)
            )
            if not filtered:
                part_note = f" cho **Part {classified.part}**" if classified.part else ""
                return _TurnExecutionOutput(
                    intent=intent,
                    status=AnswerStatus.ANSWERED,
                    answer=f"Hiện chưa có đề luyện nào đang xuất bản{part_note} trong kho đề.",
                    sources=(),
                    warnings=(),
                    llm_calls=llm_calls,
                    input_tokens=in_tokens,
                    output_tokens=out_tokens,
                )

            selected = filtered[:6]
            allowed_quiz_ids = {str(q.quiz_id) for q in selected}
            candidate_sources = [
                SourceRef(
                    type=SourceType.CATALOG,
                    ref_id=str(q.quiz_id),
                    label=f"{q.title} ({'PRO' if q.premium else 'FREE'})",
                )
                for q in selected
            ]
            formatted = format_practice_quizzes_answer(selected, classified.part)
            clean_text, valid_sources, cite_warnings = validate_output_and_citations(
                formatted,
                candidate_sources,
                allowed_quiz_ids,
            )
            return _TurnExecutionOutput(
                intent=intent,
                status=AnswerStatus.ANSWERED,
                answer=clean_text,
                sources=valid_sources,
                warnings=tuple(cite_warnings),
                llm_calls=llm_calls,
                input_tokens=in_tokens,
                output_tokens=out_tokens,
            )

        return _TurnExecutionOutput(
            intent=Intent.CLARIFY,
            status=AnswerStatus.CLARIFICATION_REQUIRED,
            answer="Mình chưa rõ ý bạn, bạn có thể diễn đạt cụ thể hơn được không?",
            sources=(),
            warnings=(),
            llm_calls=llm_calls,
            input_tokens=in_tokens,
            output_tokens=out_tokens,
        )


class _TurnExecutionOutput:
    def __init__(
        self,
        *,
        intent: Intent,
        status: AnswerStatus,
        answer: str,
        sources: tuple[SourceRef, ...],
        warnings: tuple[WarningCode, ...],
        llm_calls: int,
        input_tokens: int,
        output_tokens: int,
    ) -> None:
        self.intent = intent
        self.status = status
        self.answer = answer
        self.sources = sources
        self.warnings = warnings
        self.llm_calls = llm_calls
        self.input_tokens = input_tokens
        self.output_tokens = output_tokens
