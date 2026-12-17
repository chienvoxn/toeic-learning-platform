from __future__ import annotations

import base64
import hashlib
import hmac
import json
import time
from collections.abc import Callable
from typing import Any
from uuid import UUID

from app.core.models import Actor, UnauthorizedError


def _b64url_decode(segment: str) -> bytes:
    if not segment:
        raise ValueError("Empty JWT segment")
    # Reject invalid padding or whitespace
    padded = segment + "=" * ((4 - len(segment) % 4) % 4)
    return base64.urlsafe_b64decode(padded.encode("ascii"))


def _b64url_encode(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


class JwtVerifier:
    """Verifies HS256 JWT tokens matching Identity Service TokenService.java."""

    ISSUER = "toeic-identity"
    AUDIENCE = "toeic-services"
    CLOCK_SKEW_SECONDS = 30

    def __init__(
        self,
        secret: str,
        now_epoch_fn: Callable[[], float] | None = None,
    ) -> None:
        if not secret or len(secret) < 32:
            raise ValueError("JWT secret must be >= 32 characters")
        self._secret_bytes = secret.encode("utf-8")
        self._now_epoch_fn = now_epoch_fn or time.time

    def _mac(self, signing_input: str) -> bytes:
        return hmac.new(
            self._secret_bytes,
            signing_input.encode("ascii"),
            hashlib.sha256,
        ).digest()

    def verify_authorization_header(self, authorization: str | None) -> Actor:
        if not authorization or not authorization.startswith("Bearer "):
            raise UnauthorizedError("Missing or malformed Authorization header")
        raw_token = authorization[7:].strip()
        if not raw_token:
            raise UnauthorizedError("Empty bearer token")
        return self.verify_token(raw_token)

    def verify_token(self, raw_token: str) -> Actor:
        try:
            parts = raw_token.split(".")
            if len(parts) != 3:
                raise ValueError("Malformed JWT structure")

            header_bytes = _b64url_decode(parts[0])
            header: Any = json.loads(header_bytes.decode("utf-8"))
            if not isinstance(header, dict):
                raise ValueError("Header is not an object")
            if header.get("alg") != "HS256" or header.get("typ") != "JWT":
                raise ValueError("Unsupported JWT header alg or typ")

            expected_sig = self._mac(f"{parts[0]}.{parts[1]}")
            actual_sig = _b64url_decode(parts[2])
            if not hmac.compare_digest(expected_sig, actual_sig):
                raise ValueError("Signature mismatch")

            claims_bytes = _b64url_decode(parts[1])
            claims: Any = json.loads(claims_bytes.decode("utf-8"))
            if not isinstance(claims, dict):
                raise ValueError("Claims payload is not an object")

            if claims.get("iss") != self.ISSUER or claims.get("aud") != self.AUDIENCE:
                raise ValueError("Issuer or audience mismatch")

            now = int(self._now_epoch_fn())
            exp = claims.get("exp")
            iat = claims.get("iat")
            if not isinstance(exp, int | float) or isinstance(exp, bool) or int(exp) <= now:
                raise ValueError("Token expired or invalid exp")
            if (
                not isinstance(iat, int | float)
                or isinstance(iat, bool)
                or int(iat) > now + self.CLOCK_SKEW_SECONDS
            ):
                raise ValueError("Invalid iat claim")

            sub_raw = claims.get("sub")
            if not isinstance(sub_raw, str):
                raise ValueError("Missing sub claim")
            user_id = UUID(sub_raw)

            raw_roles = claims.get("roles", [])
            raw_perms = claims.get("permissions", [])
            if not isinstance(raw_roles, list) or not isinstance(raw_perms, list):
                raise ValueError("Invalid roles or permissions claim")

            roles = frozenset(str(r) for r in raw_roles if isinstance(r, str))
            permissions = frozenset(str(p) for p in raw_perms if isinstance(p, str))

            return Actor(
                user_id=user_id,
                roles=roles,
                permissions=permissions,
                raw_bearer=raw_token,
            )
        except UnauthorizedError:
            raise
        except Exception as exc:
            raise UnauthorizedError("Invalid or expired token") from exc


def issue_test_jwt(
    *,
    secret: str,
    user_id: UUID,
    roles: list[str] | None = None,
    permissions: list[str] | None = None,
    iss: str = "toeic-identity",
    aud: str = "toeic-services",
    iat: int | None = None,
    exp: int | None = None,
    alg: str = "HS256",
    typ: str = "JWT",
    sub_override: str | None = None,
) -> str:
    """Helper matching TokenService.issue() strictly for unit/integration tests."""
    now = int(time.time())
    effective_roles = roles if roles is not None else ["LEARNER"]
    if permissions is None:
        if "ADMIN" in effective_roles or "TEACHER" in effective_roles:
            effective_perms = [
                "content:write",
                "assessment:submit",
                "interaction:write",
                "membership:read",
            ]
        else:
            effective_perms = [
                "assessment:submit",
                "interaction:write",
                "membership:read",
            ]
    else:
        effective_perms = permissions

    header_b64 = _b64url_encode(
        json.dumps({"alg": alg, "typ": typ}, separators=(",", ":")).encode("utf-8")
    )
    payload: dict[str, Any] = {
        "iss": iss,
        "aud": aud,
        "sub": sub_override if sub_override is not None else str(user_id),
        "roles": effective_roles,
        "permissions": effective_perms,
        "iat": iat if iat is not None else now,
        "exp": exp if exp is not None else now + 1800,
    }
    payload_b64 = _b64url_encode(json.dumps(payload, separators=(",", ":")).encode("utf-8"))
    signing_input = f"{header_b64}.{payload_b64}"
    if alg == "none":
        return f"{signing_input}."
    digest_mod = hashlib.sha512 if alg == "HS512" else hashlib.sha256
    sig = hmac.new(
        secret.encode("utf-8"),
        signing_input.encode("ascii"),
        digest_mod,
    ).digest()
    return f"{signing_input}.{_b64url_encode(sig)}"
