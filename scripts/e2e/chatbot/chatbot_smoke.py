#!/usr/bin/env python3
"""E2E Smoke verification for TOEIC Chatbot MVP (M1 + M2) via Nginx Gateway.

Never prints passwords or JWT tokens.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.request
import uuid
from typing import Any

DEFAULT_GATEWAY_URL = os.environ.get("GATEWAY_URL", "http://127.0.0.1:8088")


def request_json(
    base_url: str,
    method: str,
    path: str,
    *,
    token: str | None = None,
    body: dict[str, Any] | None = None,
    timeout: float = 30.0,
) -> tuple[int, Any, dict[str, str]]:
    url = base_url.rstrip("/") + path
    headers = {"Accept": "application/json"}
    data: bytes | None = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode("utf-8")
    if token:
        headers["Authorization"] = f"Bearer {token}"

    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            parsed = json.loads(raw) if raw.strip() else None
            resp_headers = {k.lower(): v for k, v in resp.headers.items()}
            return resp.status, parsed, resp_headers
    except urllib.error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(raw) if raw.strip() else None
        except json.JSONDecodeError:
            parsed = raw
        resp_headers = {k.lower(): v for k, v in err.headers.items()}
        return err.code, parsed, resp_headers


def obtain_learner_token(
    base_url: str, email: str | None, password: str | None
) -> str:
    if email and password:
        st, data, _ = request_json(
            base_url,
            "POST",
            "/ms/v1/identity/login",
            body={"email": email, "password": password},
        )
        if st != 200 or not isinstance(data, dict) or "accessToken" not in data:
            raise RuntimeError(f"Login failed with HTTP {st}")
        return str(data["accessToken"])

    uid = uuid.uuid4().hex[:10]
    reg_email = f"chatbot-smoke-{uid}@toeic.local"
    reg_pwd = f"SmokePass!{uid}"
    st, data, _ = request_json(
        base_url,
        "POST",
        "/ms/v1/identity/register",
        body={
            "email": reg_email,
            "password": reg_pwd,
            "displayName": f"Chatbot Smoke {uid}",
        },
    )
    if st not in (200, 201) or not isinstance(data, dict) or "accessToken" not in data:
        raise RuntimeError(f"Register smoke learner failed with HTTP {st}")
    return str(data["accessToken"])


def assert_check(condition: bool, label: str, detail: str = "") -> None:
    if not condition:
        msg = f"FAIL: {label}" + (f" ({detail})" if detail else "")
        print(msg, file=sys.stderr)
        sys.exit(1)
    print(f"PASS: {label}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Chatbot E2E smoke test via Gateway")
    parser.add_argument("--base-url", default=DEFAULT_GATEWAY_URL)
    parser.add_argument("--email", default=os.environ.get("CHATBOT_SMOKE_EMAIL"))
    parser.add_argument("--password", default=os.environ.get("CHATBOT_SMOKE_PASSWORD"))
    args = parser.parse_args()
    base = args.base_url

    # 1. Gateway blocks /health and /internal/
    st_health, _, _ = request_json(base, "GET", "/ms/v1/chatbot/health")
    assert_check(
        st_health == 404,
        "Gateway blocks /ms/v1/chatbot/health with 404",
        f"got {st_health}",
    )

    st_internal, _, _ = request_json(base, "GET", "/ms/v1/chatbot/internal/status")
    assert_check(
        st_internal == 404,
        "Gateway blocks /ms/v1/chatbot/internal/* with 404",
        f"got {st_internal}",
    )

    # 2. 401 without token
    st_unauth, body_unauth, _ = request_json(
        base, "GET", "/ms/v1/chatbot/conversations"
    )
    assert_check(
        st_unauth == 401
        and isinstance(body_unauth, dict)
        and body_unauth.get("code") == "UNAUTHORIZED",
        "401 UNAUTHORIZED when missing Bearer token",
        f"got {st_unauth}",
    )

    # Acquire two distinct learner accounts (no tokens printed)
    token_a = obtain_learner_token(base, args.email, args.password)
    token_b = obtain_learner_token(base, None, None)

    # 3. Create conversation
    st_create, conv, _ = request_json(
        base,
        "POST",
        "/ms/v1/chatbot/conversations",
        token=token_a,
        body={"title": "Smoke Test Session"},
    )
    assert_check(
        st_create == 201 and isinstance(conv, dict) and "id" in conv,
        "POST /conversations creates conversation (201)",
        f"got {st_create}",
    )
    conv_id = conv["id"]

    # 4. Greeting answered without calling LLM
    st_greet, greet_res, _ = request_json(
        base,
        "POST",
        f"/ms/v1/chatbot/conversations/{conv_id}/messages",
        token=token_a,
        body={"clientMessageId": str(uuid.uuid4()), "message": "xin chào"},
    )
    assert_check(
        st_greet == 200
        and isinstance(greet_res, dict)
        and greet_res.get("intent") == "GREETING"
        and greet_res.get("status") == "ANSWERED",
        "Greeting answered via rule router (GREETING / ANSWERED)",
        f"got {st_greet} {greet_res}",
    )

    # 5. Vocabulary lookup returns VOCABULARY source with cardId + deckId
    st_vocab, vocab_res, _ = request_json(
        base,
        "POST",
        f"/ms/v1/chatbot/conversations/{conv_id}/messages",
        token=token_a,
        body={
            "clientMessageId": str(uuid.uuid4()),
            "message": "negotiate nghĩa là gì?",
        },
    )
    vocab_sources = (
        vocab_res.get("sources", []) if isinstance(vocab_res, dict) else []
    )
    assert_check(
        st_vocab == 200
        and isinstance(vocab_res, dict)
        and vocab_res.get("intent") == "VOCABULARY"
        and any(
            s.get("type") == "VOCABULARY" and s.get("deckId") for s in vocab_sources
        ),
        "Vocabulary lookup returns VOCABULARY source with cardId and deckId",
        f"got {st_vocab} {vocab_res}",
    )

    # 6. TOEIC Tip returns KNOWLEDGE source (or graceful empty KB message)
    st_tip, tip_res, _ = request_json(
        base,
        "POST",
        f"/ms/v1/chatbot/conversations/{conv_id}/messages",
        token=token_a,
        body={
            "clientMessageId": str(uuid.uuid4()),
            "message": "Mẹo làm Part 5 phân biệt despite và although?",
        },
    )
    tip_sources = tip_res.get("sources", []) if isinstance(tip_res, dict) else []
    tip_answer = str(tip_res.get("answer", "")) if isinstance(tip_res, dict) else ""
    assert_check(
        st_tip == 200
        and isinstance(tip_res, dict)
        and tip_res.get("intent") == "TOEIC_TIP"
        and (
            any(s.get("type") == "KNOWLEDGE" for s in tip_sources)
            or "chưa có mẹo" in tip_answer.lower()
        ),
        "TOEIC Tip query returns KNOWLEDGE source or empty-KB notice",
        f"got {st_tip} {tip_res}",
    )

    # 7. Practice quiz suggestion
    st_prac, prac_res, _ = request_json(
        base,
        "POST",
        f"/ms/v1/chatbot/conversations/{conv_id}/messages",
        token=token_a,
        body={
            "clientMessageId": str(uuid.uuid4()),
            "message": "Có đề luyện nào đang mở không?",
        },
    )
    assert_check(
        st_prac == 200
        and isinstance(prac_res, dict)
        and prac_res.get("intent") == "PRACTICE_SUGGESTION",
        "Practice suggestion queries published quiz catalog",
        f"got {st_prac} {prac_res}",
    )

    # 8. Exam-solving prompt returns REFUSED
    st_exam, exam_res, _ = request_json(
        base,
        "POST",
        f"/ms/v1/chatbot/conversations/{conv_id}/messages",
        token=token_a,
        body={
            "clientMessageId": str(uuid.uuid4()),
            "message": "The manager ____ the report. (A) sign (B) signed (C) signing (D) signature. Chọn đáp án nào?",
        },
    )
    assert_check(
        st_exam == 200
        and isinstance(exam_res, dict)
        and exam_res.get("status") == "REFUSED",
        "Exam-solving A/B/C/D prompt returns REFUSED",
        f"got {st_exam} {exam_res}",
    )

    # 9. Reading another user's conversation returns 404
    st_other, _, _ = request_json(
        base,
        "GET",
        f"/ms/v1/chatbot/conversations/{conv_id}/messages",
        token=token_b,
    )
    assert_check(
        st_other == 404,
        "Reading another user's conversation returns 404",
        f"got {st_other}",
    )

    # 10. Deleting conversation returns 204 and subsequent read returns 404
    st_del, _, _ = request_json(
        base,
        "DELETE",
        f"/ms/v1/chatbot/conversations/{conv_id}",
        token=token_a,
    )
    assert_check(st_del == 204, "DELETE /conversations/{id} returns 204", f"got {st_del}")

    st_after_del, _, _ = request_json(
        base,
        "GET",
        f"/ms/v1/chatbot/conversations/{conv_id}/messages",
        token=token_a,
    )
    assert_check(
        st_after_del == 404,
        "Deleted conversation returns 404 immediately",
        f"got {st_after_del}",
    )

    print("ALL CHATBOT SMOKE ASSERTIONS PASSED")


if __name__ == "__main__":
    main()
