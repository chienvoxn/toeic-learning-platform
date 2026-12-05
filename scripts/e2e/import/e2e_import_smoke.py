"""Local E2E smoke test for Exam Package v1 import on http://127.0.0.1:18088."""
import argparse
import json
import os
from pathlib import Path
import sys
import tempfile
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import uuid

from make_demo_package import build_package


GATEWAY = "http://127.0.0.1:18088"
IMPORTS_PATH = "/ms/v1/contents/imports"


def http_json(method: str, url: str, token: str | None = None, payload: dict | None = None):
    headers = {"Accept": "application/json"}
    data = None
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode("utf-8")
    req = Request(url, data=data, headers=headers, method=method)
    try:
        with urlopen(req, timeout=30) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except HTTPError as err:
        body = err.read().decode("utf-8", errors="replace")
        try:
            return err.code, json.loads(body)
        except json.JSONDecodeError:
            return err.code, {"raw": body}


def upload_zip(url: str, token: str, zip_path: Path):
    boundary = f"----ToeicBoundary{uuid.uuid4().hex}"
    file_bytes = zip_path.read_bytes()
    body = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="file"; filename="{zip_path.name}"\r\n'
        f"Content-Type: application/zip\r\n\r\n"
    ).encode("utf-8") + file_bytes + f"\r\n--{boundary}--\r\n".encode("utf-8")
    headers = {
        "Authorization": f"Bearer {token}",
        "Content-Type": f"multipart/form-data; boundary={boundary}",
        "Accept": "application/json",
    }
    req = Request(url, data=body, headers=headers, method="POST")
    try:
        with urlopen(req, timeout=30) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        try:
            return err.code, json.loads(raw)
        except json.JSONDecodeError:
            return err.code, {"raw": raw}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gateway", default=GATEWAY)
    parser.add_argument("--email", default=os.environ.get("SMOKE_TEACHER_EMAIL", "teacher.e2e@toeic.local"))
    parser.add_argument("--password", default=os.environ.get("SMOKE_TEACHER_PASSWORD", ""))
    args = parser.parse_args()

    if not args.gateway.startswith("http://127.0.0.1:18088") and not args.gateway.startswith("http://localhost:18088"):
        print("Refusing to run against non-E2E gateway.", file=sys.stderr)
        return 2
    if not args.password:
        print("Set --password or SMOKE_TEACHER_PASSWORD.", file=sys.stderr)
        return 2

    status, login = http_json(
        "POST",
        f"{args.gateway}/ms/v1/identity/login",
        payload={"email": args.email, "password": args.password},
    )
    if status != 200 or "accessToken" not in login:
        print(f"Teacher login failed ({status}).", file=sys.stderr)
        return 1
    token = login["accessToken"]
    imports_url = f"{args.gateway}{IMPORTS_PATH}"
    tag = f"smoke-{int(time.time())}"

    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        valid_zip = build_package(
            tmp_dir / "valid_demo_package.zip",
            source_id="synthetic-demo",
            package_tag=tag,
        )
        bad_zip = build_package(
            tmp_dir / "rejected_demo_package.zip",
            source_id="unapproved-source",
            package_tag=f"bad-{tag}",
        )

        # 1. Valid upload -> 201 VALIDATED
        st_ok, body_ok = upload_zip(imports_url, token, valid_zip)
        print(f"Valid upload: {st_ok} importId={body_ok.get('importId')} state={body_ok.get('state')}")
        if st_ok != 201 or body_ok.get("state") != "VALIDATED":
            return 1
        import_id = body_ok["importId"]

        # 2. Detail + ValidationReport (must not leak answers/prompts)
        st_rep, body_rep = http_json("GET", f"{imports_url}/{import_id}", token=token)
        report_json = json.dumps(body_rep.get("report", {}))
        leaked = any(k in report_json for k in ('"correct"', '"answers"', '"prompt"', '"options"', '"passage"'))
        print(f"Report: {st_rep} state={body_rep.get('state')} leaked={leaked}")
        if st_rep != 200 or "report" not in body_rep or leaked:
            return 1

        # 3. Owner preview -> 200 with questions & answers
        st_prev, body_prev = http_json("GET", f"{imports_url}/{import_id}/preview", token=token)
        questions = body_prev.get("questions", [])
        print(f"Preview: {st_prev} questions={len(questions)}")
        if st_prev != 200 or not questions or "correct" not in questions[0]:
            return 1

        # 4. Rejected upload -> 201 REJECTED
        st_bad, body_bad = upload_zip(imports_url, token, bad_zip)
        print(f"Rejected upload: {st_bad} importId={body_bad.get('importId')} state={body_bad.get('state')}")
        if st_bad != 201 or body_bad.get("state") != "REJECTED":
            return 1

        # 5. Commit -> 200 COMMITTED with resultRefs
        st_com1, body_com1 = http_json("POST", f"{imports_url}/{import_id}/commit", token=token, payload={})
        refs1 = body_com1.get("resultRefs", [])
        print(f"Commit 1: {st_com1} state={body_com1.get('state')} refs={len(refs1)}")
        if st_com1 != 200 or body_com1.get("state") != "COMMITTED" or not refs1:
            return 1

        # 6. Idempotent repeat commit -> 200 same resultRefs
        st_com2, body_com2 = http_json("POST", f"{imports_url}/{import_id}/commit", token=token, payload={})
        same_refs = body_com2.get("resultRefs") == refs1
        print(f"Commit 2 (idempotent): {st_com2} sameRefs={same_refs}")
        if st_com2 != 200 or not same_refs:
            return 1

        # 7. Re-upload committed package -> 409 IMPORT_ALREADY_COMMITTED + resultRefs
        st_dup, body_dup = upload_zip(imports_url, token, valid_zip)
        dup_refs = body_dup.get("details", {}).get("resultRefs")
        print(f"Re-upload committed: {st_dup} code={body_dup.get('code')} hasRefs={bool(dup_refs)}")
        if st_dup != 409 or body_dup.get("code") != "IMPORT_ALREADY_COMMITTED" or not dup_refs:
            return 1

    print("E2E import smoke PASSED.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
