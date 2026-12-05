#!/usr/bin/env python3
"""E2E access-matrix verification for Listening CATALOG vs PRIVATE boundaries.

Runs against a live toeic-e2e stack (default http://127.0.0.1:18088) using
accounts from %LOCALAPPDATA%\\toeic-e2e\\accounts.json.
Never prints passwords or JWT tokens.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any


BASE_LISTENING = "/ms/v1/contents/listening"
BASE_IDENTITY = "/ms/v1/identity"
DEFAULT_BASE_URL = "http://127.0.0.1:18088"
SAMPLE_YOUTUBE_URL = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"


class CheckResult:
    def __init__(self, name: str, status: str, detail: str) -> None:
        self.name = name
        self.status = status  # PASS | FAIL | SKIP
        self.detail = detail


def default_accounts_path() -> Path:
    local_app_data = os.environ.get("LOCALAPPDATA")
    if local_app_data:
        return Path(local_app_data) / "toeic-e2e" / "accounts.json"
    return Path.home() / "AppData" / "Local" / "toeic-e2e" / "accounts.json"


def load_accounts(path: Path) -> dict[str, dict[str, Any]]:
    if not path.is_file():
        raise FileNotFoundError(f"Accounts file not found: {path}")
    raw = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(raw, list):
        raise ValueError("accounts.json must contain a JSON list")
    by_label: dict[str, dict[str, Any]] = {}
    for entry in raw:
        if isinstance(entry, dict) and isinstance(entry.get("label"), str):
            by_label[entry["label"]] = entry
    for required in ("learner-a", "learner-b", "teacher", "admin"):
        if required not in by_label:
            raise KeyError(f"Missing required account label in accounts.json: {required}")
    return by_label


def request_json(
    base_url: str,
    method: str,
    path: str,
    *,
    token: str | None = None,
    body: dict[str, Any] | None = None,
    timeout: float = 10.0,
) -> tuple[int, Any]:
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
            return resp.status, parsed
    except urllib.error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(raw) if raw.strip() else None
        except json.JSONDecodeError:
            parsed = None
        return err.code, parsed


def login_account(base_url: str, account: dict[str, Any]) -> str:
    payload = {
        "email": account["email"],
        "password": account["password"],
    }
    for delay in (6, 12, 24, None):
        status, data = request_json(
            base_url, "POST", f"{BASE_IDENTITY}/login", body=payload
        )
        if status == 200 and isinstance(data, dict) and isinstance(data.get("accessToken"), str):
            return data["accessToken"]
        if status != 429 or delay is None:
            raise RuntimeError(
                f"Login failed for {account.get('label', 'unknown')} with HTTP {status}"
            )
        time.sleep(delay)
    raise RuntimeError(f"Login exhausted retries for {account.get('label', 'unknown')}")


def fetch_all_catalog_ids(base_url: str, token: str, max_pages: int = 10) -> tuple[int, list[dict[str, Any]]]:
    items: list[dict[str, Any]] = []
    for page in range(max_pages):
        status, data = request_json(
            base_url, "GET", f"{BASE_LISTENING}/lessons?page={page}", token=token
        )
        if status != 200 or not isinstance(data, dict):
            return status, items
        page_items = data.get("items") or []
        items.extend(page_items)
        size = int(data.get("size") or 20)
        total = int(data.get("total") or len(items))
        if (page + 1) * size >= total or not page_items:
            break
    return 200, items


def try_create_youtube_lesson(
    base_url: str, token: str, *, scope: str, title: str
) -> tuple[int, dict[str, Any] | None]:
    payload = {
        "scope": scope,
        "title": title,
        "description": "Automated access matrix check",
        "topic": "BUSINESS",
        "level": "BEGINNER",
        "sourceType": "YOUTUBE",
        "youtubeUrl": SAMPLE_YOUTUBE_URL,
        "rightsConfirmed": True,
    }
    status, data = request_json(
        base_url, "POST", f"{BASE_LISTENING}/lessons", token=token, body=payload
    )
    return status, data if isinstance(data, dict) else None


def run_matrix(base_url: str, accounts_path: Path) -> list[CheckResult]:
    accounts = load_accounts(accounts_path)
    tokens: dict[str, str] = {}
    for label in ("learner-a", "learner-b", "teacher", "admin"):
        tokens[label] = login_account(base_url, accounts[label])

    results: list[CheckResult] = []
    created_by_script: list[tuple[str, str]] = []  # (token_label, lesson_id)

    try:
        # 1. learner-a GET /lessons -> 200, only CATALOG PUBLISHED
        status_cat, catalog_items = fetch_all_catalog_ids(base_url, tokens["learner-a"])
        if status_cat != 200:
            results.append(CheckResult(
                "learner-a GET /lessons",
                "FAIL",
                f"Expected HTTP 200, got {status_cat}",
            ))
        else:
            invalid_items = [
                item.get("id")
                for item in catalog_items
                if (item.get("scope") not in (None, "CATALOG"))
                or (item.get("status") not in (None, "PUBLISHED"))
            ]
            if invalid_items:
                results.append(CheckResult(
                    "learner-a GET /lessons",
                    "FAIL",
                    f"Non-CATALOG/non-PUBLISHED entries leaked: {invalid_items}",
                ))
            else:
                results.append(CheckResult(
                    "learner-a GET /lessons",
                    "PASS",
                    f"HTTP 200, {len(catalog_items)} catalog item(s), no PRIVATE items leaked",
                ))

        catalog_id = catalog_items[0]["id"] if catalog_items else None

        # 2. learner-a PRIVATE lesson isolation vs learner-b, teacher, admin
        priv_id: str | None = None
        c_status, c_data = try_create_youtube_lesson(
            base_url,
            tokens["learner-a"],
            scope="PRIVATE",
            title=f"E2E Access Matrix Private {int(time.time())}",
        )
        if c_status == 201 and c_data and isinstance(c_data.get("id"), str):
            priv_id = c_data["id"]
            created_by_script.append(("learner-a", priv_id))
        else:
            mine_status, mine_data = request_json(
                base_url, "GET", f"{BASE_LISTENING}/lessons/mine?scope=PRIVATE", token=tokens["learner-a"]
            )
            if mine_status == 200 and isinstance(mine_data, dict):
                mine_items = mine_data.get("items") or []
                if mine_items and isinstance(mine_items[0].get("id"), str):
                    priv_id = mine_items[0]["id"]

        if not priv_id:
            results.append(CheckResult(
                "PRIVATE lesson isolation (learner-b / teacher / admin)",
                "SKIP",
                f"Could not create YouTube PRIVATE lesson (HTTP {c_status}) and learner-a has no existing PRIVATE lesson",
            ))
        else:
            # Verify learner-b GET /lessons/{priv_id} -> 404
            b_get_status, _ = request_json(
                base_url, "GET", f"{BASE_LISTENING}/lessons/{priv_id}", token=tokens["learner-b"]
            )
            _, b_catalog_items = fetch_all_catalog_ids(base_url, tokens["learner-b"])
            b_catalog_ids = {item.get("id") for item in b_catalog_items}
            if b_get_status == 404 and priv_id not in b_catalog_ids:
                results.append(CheckResult(
                    "learner-b isolation on learner-a PRIVATE lesson",
                    "PASS",
                    f"GET /lessons/{{priv_id}} -> HTTP 404, absent from learner-b /lessons",
                ))
            else:
                results.append(CheckResult(
                    "learner-b isolation on learner-a PRIVATE lesson",
                    "FAIL",
                    f"Expected 404 and absent from catalog; got HTTP {b_get_status}, in_catalog={priv_id in b_catalog_ids}",
                ))

            # Verify teacher GET /lessons/{priv_id} -> 404
            t_get_status, _ = request_json(
                base_url, "GET", f"{BASE_LISTENING}/lessons/{priv_id}", token=tokens["teacher"]
            )
            if t_get_status == 404:
                results.append(CheckResult(
                    "teacher GET learner-a PRIVATE lesson",
                    "PASS",
                    "HTTP 404",
                ))
            else:
                results.append(CheckResult(
                    "teacher GET learner-a PRIVATE lesson",
                    "FAIL",
                    f"Expected HTTP 404, got {t_get_status}",
                ))

            # Verify admin cannot access/play PRIVATE lesson (D10)
            a_get_status, _ = request_json(
                base_url, "GET", f"{BASE_LISTENING}/lessons/{priv_id}", token=tokens["admin"]
            )
            a_play_status, _ = request_json(
                base_url, "POST", f"{BASE_LISTENING}/lessons/{priv_id}/playback", token=tokens["admin"]
            )
            if a_get_status in (403, 404) and a_play_status in (403, 404):
                results.append(CheckResult(
                    "admin blocked from PRIVATE lesson playback (D10)",
                    "PASS",
                    f"GET -> HTTP {a_get_status}, POST /playback -> HTTP {a_play_status}",
                ))
            else:
                results.append(CheckResult(
                    "admin blocked from PRIVATE lesson playback (D10)",
                    "FAIL",
                    f"Expected 403/404; got GET={a_get_status}, playback={a_play_status}",
                ))

        # 3. learner-a POST /lessons scope=CATALOG -> 403 (AT-A02)
        cat_create_status, _ = try_create_youtube_lesson(
            base_url,
            tokens["learner-a"],
            scope="CATALOG",
            title="Unauthorized Catalog Attempt",
        )
        if cat_create_status == 403:
            results.append(CheckResult(
                "learner-a POST /lessons scope=CATALOG (AT-A02)",
                "PASS",
                "HTTP 403",
            ))
        else:
            results.append(CheckResult(
                "learner-a POST /lessons scope=CATALOG (AT-A02)",
                "FAIL",
                f"Expected HTTP 403, got {cat_create_status}",
            ))

        # 4. learner-a publish/archive/PUT on teacher CATALOG lesson -> 403/404
        if not catalog_id:
            results.append(CheckResult(
                "learner-a mutate teacher CATALOG lesson",
                "SKIP",
                "No published CATALOG lesson found in /lessons",
            ))
        else:
            pub_status, _ = request_json(
                base_url,
                "POST",
                f"{BASE_LISTENING}/lessons/{catalog_id}/publish",
                token=tokens["learner-a"],
                body={"version": 0},
            )
            arch_status, _ = request_json(
                base_url,
                "POST",
                f"{BASE_LISTENING}/lessons/{catalog_id}/archive",
                token=tokens["learner-a"],
                body={"version": 0},
            )
            put_status, _ = request_json(
                base_url,
                "PUT",
                f"{BASE_LISTENING}/lessons/{catalog_id}",
                token=tokens["learner-a"],
                body={"version": 0, "title": "Tampered"},
            )
            if all(code in (403, 404) for code in (pub_status, arch_status, put_status)):
                results.append(CheckResult(
                    "learner-a mutate teacher CATALOG lesson",
                    "PASS",
                    f"publish={pub_status}, archive={arch_status}, put={put_status}",
                ))
            else:
                results.append(CheckResult(
                    "learner-a mutate teacher CATALOG lesson",
                    "FAIL",
                    f"Expected 403/404; got publish={pub_status}, archive={arch_status}, put={put_status}",
                ))

        # 5. Unauthenticated requests -> 401
        target_detail_id = catalog_id or priv_id or "00000000-0000-0000-0000-000000000000"
        anon_get, _ = request_json(base_url, "GET", f"{BASE_LISTENING}/lessons/{target_detail_id}")
        anon_post_lesson, _ = request_json(
            base_url, "POST", f"{BASE_LISTENING}/lessons", body={"scope": "PRIVATE", "title": "Anon"}
        )
        anon_post_upload, _ = request_json(
            base_url,
            "POST",
            f"{BASE_LISTENING}/media/uploads",
            body={"fileName": "a.mp4", "sizeBytes": 1024, "contentType": "video/mp4"},
        )
        if anon_get == 401 and anon_post_lesson == 401 and anon_post_upload == 401:
            results.append(CheckResult(
                "Unauthenticated endpoints return 401",
                "PASS",
                "GET /lessons/{id}=401, POST /lessons=401, POST /media/uploads=401",
            ))
        else:
            results.append(CheckResult(
                "Unauthenticated endpoints return 401",
                "FAIL",
                f"Expected 401; got detail={anon_get}, post_lesson={anon_post_lesson}, post_upload={anon_post_upload}",
            ))

        # 6. Teacher creates, publishes, verifies learner visibility, then archives & verifies disappearance
        t_create_status, t_created = try_create_youtube_lesson(
            base_url,
            tokens["teacher"],
            scope="CATALOG",
            title=f"E2E Access Matrix Catalog {int(time.time())}",
        )
        if t_create_status != 201 or not t_created or not isinstance(t_created.get("id"), str):
            results.append(CheckResult(
                "Teacher CATALOG publish/archive visibility lifecycle",
                "SKIP",
                f"Teacher could not create YouTube CATALOG lesson without media upload (HTTP {t_create_status})",
            ))
        else:
            t_id = t_created["id"]
            created_by_script.append(("teacher", t_id))
            t_ver = t_created.get("version", 0)
            p_status, p_data = request_json(
                base_url,
                "POST",
                f"{BASE_LISTENING}/lessons/{t_id}/publish",
                token=tokens["teacher"],
                body={"version": t_ver},
            )
            if p_status != 200 or not isinstance(p_data, dict):
                results.append(CheckResult(
                    "Teacher CATALOG publish/archive visibility lifecycle",
                    "FAIL",
                    f"Teacher publish failed with HTTP {p_status}",
                ))
            else:
                _, after_pub = fetch_all_catalog_ids(base_url, tokens["learner-a"])
                visible_after_pub = any(item.get("id") == t_id for item in after_pub)

                a_status, _ = request_json(
                    base_url,
                    "POST",
                    f"{BASE_LISTENING}/lessons/{t_id}/archive",
                    token=tokens["teacher"],
                    body={"version": p_data.get("version", t_ver + 1)},
                )
                _, after_arch = fetch_all_catalog_ids(base_url, tokens["learner-a"])
                visible_after_arch = any(item.get("id") == t_id for item in after_arch)

                if visible_after_pub and a_status == 200 and not visible_after_arch:
                    results.append(CheckResult(
                        "Teacher CATALOG publish/archive visibility lifecycle",
                        "PASS",
                        "Visible to learner after publish, hidden after archive",
                    ))
                else:
                    results.append(CheckResult(
                        "Teacher CATALOG publish/archive visibility lifecycle",
                        "FAIL",
                        f"visible_after_pub={visible_after_pub}, archive_status={a_status}, visible_after_arch={visible_after_arch}",
                    ))
    finally:
        for owner_label, lesson_id in reversed(created_by_script):
            request_json(
                base_url,
                "DELETE",
                f"{BASE_LISTENING}/lessons/{lesson_id}",
                token=tokens[owner_label],
            )

    return results


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify Listening CATALOG/PRIVATE access matrix against a running stack."
    )
    parser.add_argument(
        "--base-url",
        default=DEFAULT_BASE_URL,
        help=f"Gateway base URL (default: {DEFAULT_BASE_URL})",
    )
    parser.add_argument(
        "--accounts",
        type=Path,
        default=default_accounts_path(),
        help="Path to accounts.json (default: %%LOCALAPPDATA%%\\toeic-e2e\\accounts.json)",
    )
    args = parser.parse_args(argv)

    try:
        results = run_matrix(args.base_url, args.accounts)
    except Exception as exc:  # noqa: BLE001
        print(f"[ERROR] {exc}", file=sys.stderr)
        return 2

    failures = 0
    for item in results:
        print(f"[{item.status}] {item.name}: {item.detail}")
        if item.status == "FAIL":
            failures += 1

    return 1 if failures > 0 else 0


if __name__ == "__main__":
    raise SystemExit(main())
