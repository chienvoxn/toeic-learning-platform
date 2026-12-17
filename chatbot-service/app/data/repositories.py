from __future__ import annotations

import base64
from datetime import datetime
from typing import Any
from uuid import UUID, uuid4

from sqlalchemy import delete, desc, select, text, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.models import (
    AnswerStatus,
    Conversation,
    IdempotencyConflictError,
    Intent,
    InvalidParameterError,
    MessageRecord,
    MessageRole,
    NotFoundError,
    PaginatedList,
    SendMessageResult,
    SourceRef,
    SourceType,
    TurnInProgressError,
    TurnStatus,
    WarningCode,
)
from app.core.ports import BeginTurnOutcome
from app.data.db import ChatTurnRow, ConversationRow, MessageRow

PURGE_ADVISORY_LOCK_KEY = 80892026
DEFAULT_CONVERSATION_TITLE = "Cuộc trò chuyện mới"


def _encode_cursor(raw: str) -> str:
    return base64.urlsafe_b64encode(raw.encode("utf-8")).rstrip(b"=").decode("ascii")


def _decode_cursor(cursor: str) -> str:
    try:
        padded = cursor + "=" * ((4 - len(cursor) % 4) % 4)
        return base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8")
    except Exception as exc:
        raise InvalidParameterError("Invalid pagination cursor") from exc


def _serialize_sources(sources: tuple[SourceRef, ...]) -> list[dict[str, Any]]:
    result: list[dict[str, Any]] = []
    for src in sources:
        item: dict[str, Any] = {
            "type": src.type.value,
            "refId": src.ref_id,
            "label": src.label,
        }
        if src.deck_id is not None:
            item["deckId"] = src.deck_id
        result.append(item)
    return result


def _deserialize_sources(raw: list[dict[str, Any]] | None) -> tuple[SourceRef, ...]:
    if not raw:
        return ()
    items: list[SourceRef] = []
    for entry in raw:
        try:
            items.append(
                SourceRef(
                    type=SourceType(str(entry["type"])),
                    ref_id=str(entry["refId"]),
                    label=str(entry["label"]),
                    deck_id=(str(entry["deckId"]) if entry.get("deckId") is not None else None),
                )
            )
        except Exception:
            continue
    return tuple(items)


def _deserialize_warnings(raw: list[str] | None) -> tuple[WarningCode, ...]:
    if not raw:
        return ()
    items: list[WarningCode] = []
    for code in raw:
        try:
            items.append(WarningCode(str(code)))
        except Exception:
            continue
    return tuple(items)


def _to_conversation(row: ConversationRow) -> Conversation:
    return Conversation(
        id=row.id,
        owner_id=row.owner_id,
        title=row.title,
        created_at=row.created_at,
        updated_at=row.updated_at,
        deleted_at=row.deleted_at,
    )


def _to_message(row: MessageRow) -> MessageRecord:
    return MessageRecord(
        id=row.id,
        conversation_id=row.conversation_id,
        turn_id=row.turn_id,
        role=MessageRole(row.role),
        content=row.content,
        status=AnswerStatus(row.status) if row.status else None,
        intent=Intent(row.intent) if row.intent else None,
        sources=_deserialize_sources(row.sources),
        warnings=_deserialize_warnings(row.warnings),
        created_at=row.created_at,
    )


class SqlAlchemyChatRepository:
    def __init__(self, session_factory: async_sessionmaker[AsyncSession]) -> None:
        self._session_factory = session_factory

    async def create_conversation(self, owner_id: UUID, title: str, now: datetime) -> Conversation:
        clean_title = title.strip() if title.strip() else DEFAULT_CONVERSATION_TITLE
        row = ConversationRow(
            id=uuid4(),
            owner_id=owner_id,
            title=clean_title[:120],
            created_at=now,
            updated_at=now,
            deleted_at=None,
        )
        async with self._session_factory() as session:
            async with session.begin():
                session.add(row)
            return _to_conversation(row)

    async def list_conversations(
        self, owner_id: UUID, cursor: str | None, limit: int
    ) -> PaginatedList[Conversation]:
        safe_limit = max(1, min(limit, 50))
        stmt = select(ConversationRow).where(
            ConversationRow.owner_id == owner_id,
            ConversationRow.deleted_at.is_(None),
        )
        if cursor:
            decoded = _decode_cursor(cursor)
            parts = decoded.split("|", 1)
            if len(parts) != 2:
                raise InvalidParameterError("Malformed conversation cursor")
            try:
                cursor_dt = datetime.fromisoformat(parts[0])
                cursor_id = UUID(parts[1])
            except Exception as exc:
                raise InvalidParameterError("Malformed conversation cursor") from exc
            stmt = stmt.where(
                (ConversationRow.updated_at < cursor_dt)
                | ((ConversationRow.updated_at == cursor_dt) & (ConversationRow.id < cursor_id))
            )

        stmt = stmt.order_by(desc(ConversationRow.updated_at), desc(ConversationRow.id)).limit(
            safe_limit + 1
        )

        async with self._session_factory() as session:
            rows = list((await session.scalars(stmt)).all())

        next_cursor: str | None = None
        if len(rows) > safe_limit:
            rows = rows[:safe_limit]
            last = rows[-1]
            next_cursor = _encode_cursor(f"{last.updated_at.isoformat()}|{last.id}")

        return PaginatedList(
            items=[_to_conversation(r) for r in rows],
            next_cursor=next_cursor,
        )

    async def get_conversation(self, owner_id: UUID, conversation_id: UUID) -> Conversation | None:
        stmt = select(ConversationRow).where(
            ConversationRow.id == conversation_id,
            ConversationRow.owner_id == owner_id,
            ConversationRow.deleted_at.is_(None),
        )
        async with self._session_factory() as session:
            row = await session.scalar(stmt)
            return _to_conversation(row) if row is not None else None

    async def list_messages(
        self, owner_id: UUID, conversation_id: UUID, cursor: str | None, limit: int
    ) -> PaginatedList[MessageRecord]:
        safe_limit = max(1, min(limit, 100))
        async with self._session_factory() as session:
            conv = await session.scalar(
                select(ConversationRow).where(
                    ConversationRow.id == conversation_id,
                    ConversationRow.owner_id == owner_id,
                    ConversationRow.deleted_at.is_(None),
                )
            )
            if conv is None:
                raise NotFoundError("Conversation not found")

            stmt = select(MessageRow).where(MessageRow.conversation_id == conversation_id)
            if cursor:
                decoded = _decode_cursor(cursor)
                parts = decoded.split("|", 2)
                if len(parts) != 3:
                    raise InvalidParameterError("Malformed message cursor")
                try:
                    c_dt = datetime.fromisoformat(parts[0])
                    c_ord = int(parts[1])
                    c_id = UUID(parts[2])
                except Exception as exc:
                    raise InvalidParameterError("Malformed message cursor") from exc
                stmt = stmt.where(
                    (MessageRow.created_at > c_dt)
                    | ((MessageRow.created_at == c_dt) & (MessageRow.ordinal > c_ord))
                    | (
                        (MessageRow.created_at == c_dt)
                        & (MessageRow.ordinal == c_ord)
                        & (MessageRow.id > c_id)
                    )
                )

            stmt = stmt.order_by(
                MessageRow.created_at.asc(),
                MessageRow.ordinal.asc(),
                MessageRow.id.asc(),
            ).limit(safe_limit + 1)

            rows = list((await session.scalars(stmt)).all())

        next_cursor: str | None = None
        if len(rows) > safe_limit:
            rows = rows[:safe_limit]
            last = rows[-1]
            next_cursor = _encode_cursor(f"{last.created_at.isoformat()}|{last.ordinal}|{last.id}")

        return PaginatedList(
            items=[_to_message(r) for r in rows],
            next_cursor=next_cursor,
        )

    async def soft_delete_conversation(
        self, owner_id: UUID, conversation_id: UUID, now: datetime
    ) -> bool:
        async with self._session_factory() as session:
            async with session.begin():
                conv = await session.scalar(
                    select(ConversationRow)
                    .where(
                        ConversationRow.id == conversation_id,
                        ConversationRow.owner_id == owner_id,
                        ConversationRow.deleted_at.is_(None),
                    )
                    .with_for_update()
                )
                if conv is None:
                    return False

                conv.deleted_at = now
                conv.updated_at = now

                await session.execute(
                    update(ChatTurnRow)
                    .where(
                        ChatTurnRow.conversation_id == conversation_id,
                        ChatTurnRow.status == TurnStatus.RUNNING.value,
                    )
                    .values(
                        status=TurnStatus.CANCELLED.value,
                        error_code="CONVERSATION_DELETED",
                        finished_at=now,
                    )
                )
                return True

    async def begin_turn(
        self,
        *,
        owner_id: UUID,
        conversation_id: UUID,
        client_message_id: UUID,
        payload_hash: str,
        now: datetime,
        lease_expires_at: datetime,
        history_limit: int = 6,
    ) -> BeginTurnOutcome:
        try:
            async with self._session_factory() as session:
                async with session.begin():
                    conv = await session.scalar(
                        select(ConversationRow)
                        .where(
                            ConversationRow.id == conversation_id,
                            ConversationRow.owner_id == owner_id,
                            ConversationRow.deleted_at.is_(None),
                        )
                        .with_for_update()
                    )
                    if conv is None:
                        raise NotFoundError("Conversation not found")

                    # Expire any stale RUNNING turn on this conversation
                    await session.execute(
                        update(ChatTurnRow)
                        .where(
                            ChatTurnRow.conversation_id == conversation_id,
                            ChatTurnRow.status == TurnStatus.RUNNING.value,
                            ChatTurnRow.lease_expires_at <= now,
                        )
                        .values(
                            status=TurnStatus.FAILED.value,
                            error_code="LEASE_EXPIRED",
                            finished_at=now,
                        )
                    )

                    existing_by_client_id = await session.scalar(
                        select(ChatTurnRow)
                        .where(
                            ChatTurnRow.owner_id == owner_id,
                            ChatTurnRow.client_message_id == client_message_id,
                        )
                        .with_for_update()
                    )

                    if existing_by_client_id is not None:
                        if (
                            existing_by_client_id.payload_hash != payload_hash
                            or existing_by_client_id.conversation_id != conversation_id
                        ):
                            raise IdempotencyConflictError()

                        if existing_by_client_id.status == TurnStatus.COMPLETED.value:
                            assistant_msg = await session.scalar(
                                select(MessageRow).where(
                                    MessageRow.turn_id == existing_by_client_id.id,
                                    MessageRow.role == MessageRole.ASSISTANT.value,
                                )
                            )
                            if assistant_msg is not None:
                                return BeginTurnOutcome(
                                    cached_result=SendMessageResult(
                                        turn_id=existing_by_client_id.id,
                                        message_id=assistant_msg.id,
                                        status=(
                                            AnswerStatus(assistant_msg.status)
                                            if assistant_msg.status
                                            else AnswerStatus.ANSWERED
                                        ),
                                        intent=(
                                            Intent(assistant_msg.intent)
                                            if assistant_msg.intent
                                            else Intent.GREETING
                                        ),
                                        answer=assistant_msg.content,
                                        sources=_deserialize_sources(assistant_msg.sources),
                                        warnings=_deserialize_warnings(assistant_msg.warnings),
                                    )
                                )

                        if (
                            existing_by_client_id.status == TurnStatus.RUNNING.value
                            and existing_by_client_id.lease_expires_at > now
                        ):
                            raise TurnInProgressError()

                    active_running = await session.scalar(
                        select(ChatTurnRow).where(
                            ChatTurnRow.conversation_id == conversation_id,
                            ChatTurnRow.status == TurnStatus.RUNNING.value,
                        )
                    )
                    if active_running is not None and (
                        existing_by_client_id is None
                        or active_running.id != existing_by_client_id.id
                    ):
                        raise TurnInProgressError()

                    recent_rows = list(
                        (
                            await session.scalars(
                                select(MessageRow)
                                .where(MessageRow.conversation_id == conversation_id)
                                .order_by(
                                    MessageRow.created_at.desc(),
                                    MessageRow.ordinal.desc(),
                                    MessageRow.id.desc(),
                                )
                                .limit(history_limit)
                            )
                        ).all()
                    )
                    recent_rows.reverse()
                    recent_messages = [_to_message(r) for r in recent_rows]

                    if existing_by_client_id is not None:
                        existing_by_client_id.status = TurnStatus.RUNNING.value
                        existing_by_client_id.lease_expires_at = lease_expires_at
                        existing_by_client_id.error_code = None
                        existing_by_client_id.finished_at = None
                        turn_id = existing_by_client_id.id
                    else:
                        turn_id = uuid4()
                        session.add(
                            ChatTurnRow(
                                id=turn_id,
                                owner_id=owner_id,
                                conversation_id=conversation_id,
                                client_message_id=client_message_id,
                                payload_hash=payload_hash,
                                intent=None,
                                status=TurnStatus.RUNNING.value,
                                lease_expires_at=lease_expires_at,
                                error_code=None,
                                llm_calls=0,
                                input_tokens=0,
                                output_tokens=0,
                                created_at=now,
                                finished_at=None,
                            )
                        )

                    return BeginTurnOutcome(
                        turn_id=turn_id,
                        recent_messages=recent_messages,
                    )
        except IntegrityError as exc:
            err_msg = str(exc.orig) if exc.orig else str(exc)
            if "uq_chat_turns_conv_running" in err_msg:
                raise TurnInProgressError() from exc
            if "uq_chat_turns_owner_client_msg" in err_msg:
                raise IdempotencyConflictError() from exc
            raise

    async def complete_turn(
        self,
        *,
        turn_id: UUID,
        conversation_id: UUID,
        user_message: str,
        intent: Intent,
        status: AnswerStatus,
        answer: str,
        sources: tuple[SourceRef, ...],
        warnings: tuple[WarningCode, ...],
        llm_calls: int,
        input_tokens: int,
        output_tokens: int,
        now: datetime,
    ) -> SendMessageResult | None:
        async with self._session_factory() as session:
            async with session.begin():
                conv = await session.scalar(
                    select(ConversationRow)
                    .where(
                        ConversationRow.id == conversation_id,
                        ConversationRow.deleted_at.is_(None),
                    )
                    .with_for_update()
                )
                if conv is None:
                    return None

                turn = await session.scalar(
                    select(ChatTurnRow)
                    .where(
                        ChatTurnRow.id == turn_id,
                        ChatTurnRow.conversation_id == conversation_id,
                    )
                    .with_for_update()
                )
                if (
                    turn is None
                    or turn.status != TurnStatus.RUNNING.value
                    or turn.lease_expires_at <= now
                ):
                    return None

                user_msg_id = uuid4()
                assistant_msg_id = uuid4()

                session.add(
                    MessageRow(
                        id=user_msg_id,
                        conversation_id=conversation_id,
                        turn_id=turn_id,
                        role=MessageRole.USER.value,
                        ordinal=0,
                        content=user_message,
                        status=None,
                        intent=None,
                        sources=[],
                        warnings=[],
                        created_at=now,
                    )
                )
                session.add(
                    MessageRow(
                        id=assistant_msg_id,
                        conversation_id=conversation_id,
                        turn_id=turn_id,
                        role=MessageRole.ASSISTANT.value,
                        ordinal=1,
                        content=answer,
                        status=status.value,
                        intent=intent.value,
                        sources=_serialize_sources(sources),
                        warnings=[w.value for w in warnings],
                        created_at=now,
                    )
                )

                turn.intent = intent.value
                turn.status = TurnStatus.COMPLETED.value
                turn.llm_calls = llm_calls
                turn.input_tokens = input_tokens
                turn.output_tokens = output_tokens
                turn.finished_at = now

                if conv.title == DEFAULT_CONVERSATION_TITLE:
                    preview = " ".join(user_message.split())
                    if preview:
                        conv.title = preview[:57] + "..." if len(preview) > 60 else preview
                conv.updated_at = now

                return SendMessageResult(
                    turn_id=turn_id,
                    message_id=assistant_msg_id,
                    status=status,
                    intent=intent,
                    answer=answer,
                    sources=sources,
                    warnings=warnings,
                )

    async def fail_turn(
        self,
        *,
        turn_id: UUID,
        error_code: str,
        now: datetime,
    ) -> None:
        async with self._session_factory() as session:
            async with session.begin():
                await session.execute(
                    update(ChatTurnRow)
                    .where(
                        ChatTurnRow.id == turn_id,
                        ChatTurnRow.status == TurnStatus.RUNNING.value,
                    )
                    .values(
                        status=TurnStatus.FAILED.value,
                        error_code=error_code,
                        finished_at=now,
                    )
                )

    async def purge_expired_conversations(
        self,
        *,
        cutoff: datetime,
        batch_size: int = 500,
    ) -> int:
        async with self._session_factory() as session:
            async with session.begin():
                acquired = await session.scalar(
                    text("SELECT pg_try_advisory_xact_lock(:key)").bindparams(
                        key=PURGE_ADVISORY_LOCK_KEY
                    )
                )
                if not acquired:
                    return 0

                ids = list(
                    (
                        await session.scalars(
                            select(ConversationRow.id)
                            .where(
                                ConversationRow.deleted_at.is_not(None),
                                ConversationRow.deleted_at < cutoff,
                            )
                            .order_by(ConversationRow.deleted_at.asc())
                            .limit(batch_size)
                        )
                    ).all()
                )
                if not ids:
                    return 0

                await session.execute(delete(ConversationRow).where(ConversationRow.id.in_(ids)))
                return len(ids)
