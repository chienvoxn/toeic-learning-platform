from __future__ import annotations

from uuid import uuid4

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from app.core.models import ChatDomainError, RateLimitedError


def get_request_id(request: Request) -> str:
    rid = getattr(request.state, "request_id", None)
    if isinstance(rid, str) and rid:
        return rid
    incoming = request.headers.get("X-Request-ID")
    generated = incoming.strip()[:64] if incoming and incoming.strip() else str(uuid4())
    request.state.request_id = generated
    return generated


def register_exception_handlers(app: FastAPI) -> None:
    @app.exception_handler(ChatDomainError)
    async def _handle_domain_error(request: Request, exc: ChatDomainError) -> JSONResponse:
        rid = get_request_id(request)
        headers: dict[str, str] = {"Cache-Control": "no-store"}
        if isinstance(exc, RateLimitedError):
            headers["Retry-After"] = str(exc.retry_after_seconds)
        return JSONResponse(
            status_code=exc.status_code,
            content={
                "code": exc.code,
                "message": exc.message,
                "requestId": rid,
            },
            headers=headers,
        )

    @app.exception_handler(RequestValidationError)
    async def _handle_validation_error(
        request: Request, exc: RequestValidationError
    ) -> JSONResponse:
        rid = get_request_id(request)
        first_msg = "Invalid request parameters"
        errors = exc.errors()
        if errors:
            loc = ".".join(str(p) for p in errors[0].get("loc", ()))
            msg = str(errors[0].get("msg", "invalid value"))
            first_msg = f"{loc}: {msg}" if loc else msg
        return JSONResponse(
            status_code=400,
            content={
                "code": "INVALID_PARAMETER",
                "message": first_msg,
                "requestId": rid,
            },
            headers={"Cache-Control": "no-store"},
        )

    @app.exception_handler(Exception)
    async def _handle_unexpected_error(request: Request, _exc: Exception) -> JSONResponse:
        rid = get_request_id(request)
        return JSONResponse(
            status_code=503,
            content={
                "code": "DEPENDENCY_UNAVAILABLE",
                "message": "Service temporarily unavailable",
                "requestId": rid,
            },
            headers={"Cache-Control": "no-store"},
        )
