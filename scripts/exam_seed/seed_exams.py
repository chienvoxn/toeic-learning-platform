"""Validate, stage, upload and publish the structured demo exams."""

import argparse
import hashlib
import json
import os
import re
import sys
import tempfile
import uuid
from copy import deepcopy
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

ROOT = Path(__file__).resolve().parents[2]
MANIFESTS = ROOT / "content-service" / "exam-seed"
EXAMS = "/ms/v1/contents/exam-sets"
ASSET_REF = re.compile(r"[a-zA-Z0-9_-]{1,100}\.(mp3|png)")
MANIFEST_SOURCE = "Tự soạn bởi nhóm dự án (original)"
DEMO_LICENSE = "Chỉ sử dụng cho demo nội bộ, không phân phối thương mại"
AUDIO_SOURCE = "Windows built-in voices (David/Zira) - chỉ demo nội bộ"
IMAGE_SOURCE = "Tự vẽ bởi nhóm dự án"


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def manifests(only):
    paths = sorted(MANIFESTS.glob("*/manifest.json"))
    selected = [path for path in paths if only is None or path.parent.name == only]
    if not selected:
        raise ValueError("No matching demo manifest")
    for path in selected:
        manifest = read_json(path)
        if manifest["slug"] != path.parent.name:
            raise ValueError("Manifest slug must match its directory")
        yield manifest


def media_documents(manifest):
    for section in manifest["sections"]:
        for group in section["groups"]:
            for document in group["documents"]:
                if document["kind"] in {"audio", "image"}:
                    yield section["part"], group, document


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def asset_directory(assets_root, manifest, revision=None):
    directory = assets_root / manifest["slug"]
    if revision is not None:
        if revision < manifest["revision"]:
            raise ValueError("Revision cannot be older than the source manifest")
        if revision != manifest["revision"]:
            directory /= f"r{revision}"
    if not directory.resolve().is_relative_to(assets_root.resolve()):
        raise ValueError("Demo directory must stay inside the assets root")
    return directory


def prepare_manifest(manifest, assets_root, revision=None):
    directory = asset_directory(assets_root, manifest, revision)
    manifest = deepcopy(manifest)
    if revision is not None:
        manifest["revision"] = revision
    index = read_json(directory / "assets.json")["assets"]
    entries = {entry["assetRef"]: entry for entry in index}
    if len(entries) != len(index):
        raise ValueError("Duplicate assetRef in assets.json")
    paths = {}
    manifest.update(source=MANIFEST_SOURCE, license=DEMO_LICENSE)
    for _, _, doc in media_documents(manifest):
        ref = doc["assetRef"]
        if not ASSET_REF.fullmatch(ref) or ref not in entries:
            raise ValueError(f"Invalid or missing asset reference: {ref}")
        entry = entries[ref]
        expected_type = "audio/mpeg" if doc["kind"] == "audio" else "image/png"
        expected_suffix = ".mp3" if doc["kind"] == "audio" else ".png"
        path = directory / ref
        data = path.read_bytes()
        digest = sha256(data)
        if (not data or path.suffix != expected_suffix or len(data) != entry["bytes"]
                or digest != entry["sha256"] or entry["contentType"] != expected_type):
            raise ValueError(f"Asset metadata mismatch: {ref}")
        audio = doc["kind"] == "audio"
        doc.update(sha256=digest, source=AUDIO_SOURCE if audio else IMAGE_SOURCE,
                   license=DEMO_LICENSE if audio else entry["license"])
        paths[ref] = path, expected_type
    if entries.keys() != paths.keys():
        raise ValueError("assets.json contains unexpected references")
    return manifest, paths


def write_resolved(manifest, directory):
    target = directory / "manifest.resolved.json"
    if directory.resolve().is_relative_to(ROOT):
        raise ValueError("Resolved manifest must be written outside the repository")
    payload = (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    if target.is_file() and target.read_bytes() == payload:
        return target
    with tempfile.NamedTemporaryFile(dir=directory, delete=False) as temp:
        temp.write(payload)
    temporary = Path(temp.name)
    try:
        temporary.replace(target)
    finally:
        temporary.unlink(missing_ok=True)
    return target


class ApiError(Exception):
    def __init__(self, method, path, status):
        self.status = status
        super().__init__(f"{method} {path}: HTTP {status}")


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class Client:
    def __init__(self, gateway):
        url = urlsplit(gateway)
        if (url.scheme not in {"http", "https"} or not url.hostname or url.username
                or url.password or url.query or url.fragment or url.path not in {"", "/"}):
            raise ValueError("Gateway must be an HTTP(S) origin")
        if url.scheme == "http" and url.hostname not in {"127.0.0.1", "::1", "localhost"}:
            raise ValueError("Use HTTPS for a non-loopback gateway")
        self.gateway = gateway.rstrip("/")
        self.opener = build_opener(NoRedirect)
        self.token = None

    def request(self, method, path, data=None, content_type="application/json"):
        headers = {"Accept": "application/json", "Content-Type": content_type}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        request = Request(self.gateway + path, data=data, headers=headers, method=method)
        try:
            with self.opener.open(request, timeout=60) as response:
                return json.load(response)
        except HTTPError as failure:
            failure.close()
            raise ApiError(method, path, failure.code) from None
        except URLError:
            raise ValueError(f"{method} {path}: gateway unavailable") from None

    def post(self, path, payload):
        return self.request("POST", path, json.dumps(payload, ensure_ascii=False).encode("utf-8"))

    def upload(self, path, file, mime, checksum):
        data = file.read_bytes()
        if sha256(data) != checksum:
            raise ValueError(f"Asset changed during seed: {file.name}")
        boundary = uuid.uuid4().hex
        header = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; "
                  f"filename=\"{file.name}\"\r\nContent-Type: {mime}\r\n\r\n")
        body = header.encode("ascii") + data + f"\r\n--{boundary}--\r\n".encode("ascii")
        return self.request("PUT", path, body, f"multipart/form-data; boundary={boundary}")


def is_active(client, test_id, revision):
    try:
        return client.request("GET", f"{EXAMS}/{test_id}")["revision"] == revision
    except ApiError as failure:
        if failure.status == 404:
            return False
        raise


def seed(client, manifest, paths, dry_run):
    revision = manifest["revision"]
    validated = client.post(f"{EXAMS}/import?dryRun=true", manifest)
    digest = validated["manifestHash"]
    label = f"{manifest['slug']} r{revision} ({len(paths)} assets, manifest {digest})"
    if dry_run:
        return f"{label}: validated"
    staged = client.post(f"{EXAMS}/import?dryRun=false", manifest)
    if staged["manifestHash"] != digest or staged["revision"] != revision:
        raise ValueError("Content returned inconsistent revision metadata")
    test_id = str(uuid.UUID(staged["testId"]))
    if is_active(client, test_id, revision):
        return f"{label}: already published ({test_id})"
    checksums = {doc["assetRef"]: doc["sha256"] for _, _, doc in media_documents(manifest)}
    base = f"{EXAMS}/{test_id}/revisions/{revision}"
    for ref, (file, mime) in paths.items():
        try:
            client.upload(f"{base}/assets/{ref}", file, mime, checksums[ref])
        except ApiError as failure:
            if failure.status == 409 and is_active(client, test_id, revision):
                return f"{label}: already published ({test_id})"
            raise
    client.post(f"{base}/publish", None)
    return f"{label}: published ({test_id})"


def credentials(path):
    if path:
        if path.resolve().is_relative_to(ROOT):
            raise ValueError("Credentials file must be outside the repository")
        try:
            values = read_json(path)
            email, password = values["email"], values["password"]
        except (OSError, ValueError, KeyError, TypeError):
            raise ValueError("Invalid external credentials file") from None
    else:
        email = os.environ.get("EXAM_SEED_EMAIL")
        password = os.environ.get("EXAM_SEED_PASSWORD")
    if not all(isinstance(value, str) and value for value in (email, password)):
        raise ValueError("Set EXAM_SEED_EMAIL and EXAM_SEED_PASSWORD or use --credentials-file")
    return {"email": email, "password": password}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets-dir", required=True, type=Path)
    parser.add_argument("--gateway", default="http://127.0.0.1:18088")
    parser.add_argument("--only")
    parser.add_argument("--revision", type=int)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true")
    mode.add_argument("--resolve-only", action="store_true",
                      help="Write resolved manifests without logging in or calling Content")
    parser.add_argument("--credentials-file", type=Path)
    args = parser.parse_args()
    try:
        assets_root = args.assets_dir.resolve()
        if assets_root.is_relative_to(ROOT):
            raise ValueError("--assets-dir must be outside the repository")
        sources = list(manifests(args.only))
        bundles = [prepare_manifest(manifest, assets_root, args.revision) for manifest in sources]
        for source, (manifest, _) in zip(sources, bundles, strict=True):
            directory = asset_directory(assets_root, source, args.revision)
            print(f"Resolved manifest: {write_resolved(manifest, directory)}")
        if args.resolve_only:
            return 0
        client = Client(args.gateway)
        client.token = client.post("/ms/v1/identity/login", credentials(args.credentials_file))["accessToken"]
        for manifest, paths in bundles:
            print(seed(client, manifest, paths, args.dry_run))
    except (ValueError, OSError, KeyError, TypeError, ApiError) as failure:
        # In particular, never print HTTP response bodies or submitted credentials.
        print(f"Seed failed: {failure}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
