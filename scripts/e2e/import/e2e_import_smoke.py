"""Local E2E smoke test for Exam Package v1 import on http://127.0.0.1:18088."""
import argparse
import json
import os
from pathlib import Path
import sys
import tempfile
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import uuid

from make_demo_package import build_package


GATEWAY = "http://127.0.0.1:18088"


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

    status, login = http_json("POST", f"{args.gateway}/ms/v1/identity/login",
                              payload={"email": args.email, "password": args.password})
    if status != 200 or "accessToken" not in login:
        print(f"Teacher login failed ({status}): {login}", file=sys.stderr)
        return 1
    token = login["accessToken"]

    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        valid_zip = build_package(tmp_dir / "valid_demo_package.zip", source_id="synthetic-demo")
        bad_zip = build_package(tmp_dir / "rejected_demo_package.zip", source_id="unapproved-source")

        st_ok, body_ok = upload_zip(f"{args.gateway}/ms/v1/contents/import/exams", token, valid_zip)
        print(f"Valid upload: {st_ok} {body_ok}")
        if st_ok != 201 or body_ok.get("status") != "VALIDATED":
            return 1

        job_id = body_ok["jobId"]
        st_rep, body_rep = http_json("GET", f"{args.gateway}/ms/v1/contents/import/exams/{job_id}", token=token)
        print(f"Report: {st_rep} {body_rep.get('status')}")
        if st_rep != 200:
            return 1

        st_prev, body_prev = http_json("GET", f"{args.gateway}/ms/v1/contents/import/exams/{job_id}/preview", token=token)
        print(f"Preview: {st_prev} items={len(body_prev.get('items', []))}")
        if st_prev != 200:
            return 1

        st_bad, body_bad = upload_zip(f"{args.gateway}/ms/v1/contents/import/exams", token, bad_zip)
        print(f"Rejected upload: {st_bad} {body_bad}")
        if body_bad.get("status") != "REJECTED" and st_bad not in (400, 422):
            return 1

    print("E2E import smoke PASSED.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
