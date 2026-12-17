from __future__ import annotations

import ast
import os
from pathlib import Path
from uuid import uuid4

import pytest

from app.adapters.security import JwtVerifier, issue_test_jwt
from app.core.models import UnauthorizedError
from app.settings import ConfigurationError, Settings

TEST_SECRET = "super-secret-jwt-key-at-least-32-characters-long"


def test_core_layer_has_zero_framework_imports() -> None:
    core_dir = Path(__file__).resolve().parents[2] / "app" / "core"
    forbidden_roots = {
        "fastapi",
        "sqlalchemy",
        "langchain",
        "langchain_core",
        "langchain_google_genai",
        "httpx",
    }

    for py_file in core_dir.glob("*.py"):
        tree = ast.parse(py_file.read_text(encoding="utf-8"), filename=str(py_file))
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                for alias in node.names:
                    root = alias.name.split(".")[0]
                    assert root not in forbidden_roots, f"{py_file.name} imports {alias.name}"
            elif isinstance(node, ast.ImportFrom) and node.module:
                root = node.module.split(".")[0]
                assert root not in forbidden_roots, f"{py_file.name} imports from {node.module}"


def test_jwt_valid_token_and_roles() -> None:
    now = 1_800_000_000
    verifier = JwtVerifier(TEST_SECRET, now_epoch_fn=lambda: float(now))
    uid = uuid4()
    tok = issue_test_jwt(
        secret=TEST_SECRET,
        user_id=uid,
        roles=["LEARNER"],
        iat=now - 5,
        exp=now + 600,
    )
    actor = verifier.verify_authorization_header(f"Bearer {tok}")
    assert actor.user_id == uid
    assert actor.is_learner()
    assert actor.can("assessment:submit")
    assert not actor.can("rbac:manage")


@pytest.mark.parametrize(
    "case",
    [
        "missing_header",
        "wrong_signature",
        "alg_none",
        "alg_hs512",
        "wrong_iss",
        "wrong_aud",
        "expired",
        "future_iat",
        "non_uuid_sub",
    ],
)
def test_jwt_rejects_all_invalid_cases(case: str) -> None:
    now = 1_800_000_000
    verifier = JwtVerifier(TEST_SECRET, now_epoch_fn=lambda: float(now))
    uid = uuid4()

    if case == "missing_header":
        with pytest.raises(UnauthorizedError):
            verifier.verify_authorization_header(None)
        return

    kwargs: dict[str, object] = {
        "secret": TEST_SECRET,
        "user_id": uid,
        "iat": now,
        "exp": now + 600,
    }
    if case == "wrong_signature":
        kwargs["secret"] = "another-different-secret-key-at-least-32-chars"
    elif case == "alg_none":
        kwargs["alg"] = "none"
    elif case == "alg_hs512":
        kwargs["alg"] = "HS512"
    elif case == "wrong_iss":
        kwargs["iss"] = "evil-issuer"
    elif case == "wrong_aud":
        kwargs["aud"] = "wrong-audience"
    elif case == "expired":
        kwargs["exp"] = now
    elif case == "future_iat":
        kwargs["iat"] = now + 45
    elif case == "non_uuid_sub":
        kwargs["sub_override"] = "not-a-valid-uuid"

    tok = issue_test_jwt(**kwargs)  # type: ignore[arg-type]
    with pytest.raises(UnauthorizedError):
        verifier.verify_authorization_header(f"Bearer {tok}")


def test_settings_fails_closed_without_gemini_key_and_never_leaks_secret() -> None:
    with pytest.raises(ConfigurationError) as exc_info:
        Settings(
            JWT_SECRET=TEST_SECRET,
            CHATBOT_LLM_MODE="gemini",
            GEMINI_API_KEY="",
        )
    assert TEST_SECRET not in str(exc_info.value)
    assert "GEMINI_API_KEY" in str(exc_info.value)
    assert os.environ.get("LANGSMITH_TRACING") == "false"


def test_settings_fails_closed_on_embedding_dim_mismatch() -> None:
    with pytest.raises(ConfigurationError):
        Settings(
            JWT_SECRET=TEST_SECRET,
            CHATBOT_LLM_MODE="fake",
            GEMINI_EMBEDDING_DIM=1536,
        )


def test_chat_model_default_and_override_preserve_fake_mode(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("GEMINI_CHAT_MODEL", raising=False)
    settings = Settings(JWT_SECRET=TEST_SECRET, CHATBOT_LLM_MODE="auto", GEMINI_API_KEY="")
    assert settings.gemini_chat_model == "gemini-3.1-flash-lite"
    assert settings.effective_llm_mode == "fake"

    monkeypatch.setenv("GEMINI_CHAT_MODEL", "gemini-2.5-flash-lite")
    settings = Settings(JWT_SECRET=TEST_SECRET, CHATBOT_LLM_MODE="auto", GEMINI_API_KEY="")
    assert settings.gemini_chat_model == "gemini-2.5-flash-lite"
    assert settings.effective_llm_mode == "fake"
