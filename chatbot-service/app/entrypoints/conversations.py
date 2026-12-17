from __future__ import annotations

from uuid import UUID

from fastapi import APIRouter, Depends, Header, Query, Request, Response, status

from app.adapters.security import JwtVerifier
from app.core.chat_service import ChatApplicationService
from app.core.models import Actor, InvalidParameterError, SourceRef
from app.entrypoints.errors import get_request_id
from app.entrypoints.schemas import (
    CapabilitiesResponse,
    ConversationListResponse,
    ConversationResponse,
    CreateConversationRequest,
    MessageItemResponse,
    MessageListResponse,
    SendMessageRequest,
    SendMessageResponse,
    SourceRefResponse,
)

router = APIRouter(prefix="/ms/v1/chatbot", tags=["chatbot"])


def get_chat_service(request: Request) -> ChatApplicationService:
    svc: ChatApplicationService = request.app.state.chat_service
    return svc


def get_jwt_verifier(request: Request) -> JwtVerifier:
    verifier: JwtVerifier = request.app.state.jwt_verifier
    return verifier


def require_actor(
    authorization: str | None = Header(default=None, alias="Authorization"),
    verifier: JwtVerifier = Depends(get_jwt_verifier),
) -> Actor:
    return verifier.verify_authorization_header(authorization)


def _map_source(src: SourceRef) -> SourceRefResponse:
    return SourceRefResponse(
        type=src.type.value,
        refId=src.ref_id,
        label=src.label,
        deckId=src.deck_id,
    )


@router.get("/capabilities", response_model=CapabilitiesResponse)
async def get_capabilities(
    response: Response,
    _actor: Actor = Depends(require_actor),
    service: ChatApplicationService = Depends(get_chat_service),
) -> CapabilitiesResponse:
    response.headers["Cache-Control"] = "no-store"
    caps = service.get_capabilities()
    return CapabilitiesResponse(
        vocabulary=caps.vocabulary,
        tips=caps.tips,
        practice=caps.practice,
        llmMode=caps.llm_mode,
    )


@router.post(
    "/conversations",
    response_model=ConversationResponse,
    status_code=status.HTTP_201_CREATED,
)
async def create_conversation(
    response: Response,
    body: CreateConversationRequest | None = None,
    actor: Actor = Depends(require_actor),
    service: ChatApplicationService = Depends(get_chat_service),
) -> ConversationResponse:
    response.headers["Cache-Control"] = "no-store"
    title = body.title if body is not None else None
    conv = await service.create_conversation(actor, title)
    return ConversationResponse(
        id=conv.id,
        title=conv.title,
        createdAt=conv.created_at,
        updatedAt=conv.updated_at,
    )


@router.get("/conversations", response_model=ConversationListResponse)
async def list_conversations(
    response: Response,
    cursor: str | None = Query(default=None),
    limit: int = Query(default=20),
    actor: Actor = Depends(require_actor),
    service: ChatApplicationService = Depends(get_chat_service),
) -> ConversationListResponse:
    response.headers["Cache-Control"] = "no-store"
    if limit < 1 or limit > 50:
        raise InvalidParameterError("limit must be between 1 and 50")
    page = await service.list_conversations(actor, cursor, limit)
    return ConversationListResponse(
        items=[
            ConversationResponse(
                id=c.id,
                title=c.title,
                createdAt=c.created_at,
                updatedAt=c.updated_at,
            )
            for c in page.items
        ],
        nextCursor=page.next_cursor,
    )


@router.get(
    "/conversations/{conversation_id}/messages",
    response_model=MessageListResponse,
)
async def list_messages(
    conversation_id: UUID,
    response: Response,
    cursor: str | None = Query(default=None),
    limit: int = Query(default=50),
    actor: Actor = Depends(require_actor),
    service: ChatApplicationService = Depends(get_chat_service),
) -> MessageListResponse:
    response.headers["Cache-Control"] = "no-store"
    if limit < 1 or limit > 100:
        raise InvalidParameterError("limit must be between 1 and 100")
    page = await service.list_messages(actor, conversation_id, cursor, limit)
    return MessageListResponse(
        items=[
            MessageItemResponse(
                id=m.id,
                turnId=m.turn_id,
                role=m.role.value,
                content=m.content,
                status=m.status.value if m.status else None,
                intent=m.intent.value if m.intent else None,
                sources=[_map_source(s) for s in m.sources],
                warnings=[w.value for w in m.warnings],
                createdAt=m.created_at,
            )
            for m in page.items
        ],
        nextCursor=page.next_cursor,
    )


@router.post(
    "/conversations/{conversation_id}/messages",
    response_model=SendMessageResponse,
)
async def send_message(
    conversation_id: UUID,
    body: SendMessageRequest,
    request: Request,
    response: Response,
    actor: Actor = Depends(require_actor),
    service: ChatApplicationService = Depends(get_chat_service),
) -> SendMessageResponse:
    response.headers["Cache-Control"] = "no-store"
    rid = get_request_id(request)
    res = await service.send_message(
        actor=actor,
        conversation_id=conversation_id,
        client_message_id=body.clientMessageId,
        raw_message=body.message,
        request_id=rid,
    )
    return SendMessageResponse(
        turnId=res.turn_id,
        messageId=res.message_id,
        status=res.status.value,
        intent=res.intent.value,
        answer=res.answer,
        sources=[_map_source(s) for s in res.sources],
        warnings=[w.value for w in res.warnings],
    )


@router.delete(
    "/conversations/{conversation_id}",
    status_code=status.HTTP_204_NO_CONTENT,
)
async def delete_conversation(
    conversation_id: UUID,
    actor: Actor = Depends(require_actor),
    service: ChatApplicationService = Depends(get_chat_service),
) -> Response:
    await service.delete_conversation(actor, conversation_id)
    return Response(
        status_code=status.HTTP_204_NO_CONTENT,
        headers={"Cache-Control": "no-store"},
    )
