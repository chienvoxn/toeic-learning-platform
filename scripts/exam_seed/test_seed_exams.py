"""Contract tests using an HTTP stub and synthetic media bytes."""

import json
import tempfile
import threading
import unittest
from email import policy
from email.parser import BytesParser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from build_assets import speech_segments
from seed_exams import EXAMS, ApiError, Client, manifests, media_documents, prepare, seed, sha256

TEST_ID = "4ecd8202-ab0a-44d5-88f2-5d57fb88dc54"
REVISION_ID = "8531c7e2-7631-4cda-83d7-bcb6a940ca38"


class ContentStub(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, payload):
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps(payload).encode("utf-8"))

    def body(self):
        return self.rfile.read(int(self.headers["Content-Length"]))

    def do_POST(self):
        if self.path == "/ms/v1/identity/login":
            self.reply(200, {"accessToken": "stub"})
            return
        if self.headers.get("Authorization") != "Bearer stub":
            self.reply(401, {})
            return
        if self.path.startswith(f"{EXAMS}/import?dryRun="):
            dry_run = self.path.endswith("true")
            payload = json.loads(self.body())
            digest = sha256(json.dumps(payload, sort_keys=True).encode("utf-8"))
            if self.server.digest is not None and self.server.digest != digest:
                self.reply(409, {})
                return
            if not dry_run:
                self.server.digest = digest
                self.server.staged.add((payload["slug"], payload["revision"], digest))
            self.reply(200, dict(testId=None if dry_run else TEST_ID,
                                 revisionId=None if dry_run else REVISION_ID,
                                 revision=1, manifestHash=digest, dryRun=dry_run))
        elif self.path == f"{EXAMS}/{TEST_ID}/revisions/1/publish" and self.server.uploads:
            self.server.publishes += 1
            self.reply(200, {"revision": 1})
        else:
            self.reply(409, {})

    def do_GET(self):
        if self.path == f"{EXAMS}/{TEST_ID}" and self.server.publishes:
            self.reply(200, {"revision": 1})
        else:
            self.reply(404, {})

    def do_PUT(self):
        if self.server.fail_upload:
            self.server.fail_upload = False
            self.reply(503, {})
            return
        if self.server.publishes:
            self.reply(409, {})
            return
        mime = self.headers["Content-Type"]
        body = self.body()
        message = BytesParser(policy=policy.default).parsebytes(
            f"Content-Type: {mime}\r\n\r\n".encode("ascii") + body)
        parts = list(message.iter_parts())
        if (self.path != f"{EXAMS}/{TEST_ID}/revisions/1/assets/p1-audio.mp3"
                or self.headers.get("Authorization") != "Bearer stub"
                or len(parts) != 1
                or parts[0].get_param("name", header="content-disposition") != "file"
                or parts[0].get_filename() != "p1-audio.mp3"
                or parts[0].get_content_type() != "audio/mpeg"
                or parts[0].get_payload(decode=True) != b"audio fixture"):
            self.reply(400, {})
            return
        self.server.uploads += 1
        self.reply(200, {"mediaId": "same-media", "contentType": "audio/mpeg"})


class SeedTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        directory = self.root / "demo-test"
        directory.mkdir()
        self.path = directory / "p1-audio.mp3"
        self.path.write_bytes(b"audio fixture")
        entry = dict(assetRef=self.path.name, bytes=self.path.stat().st_size,
                     sha256=sha256(self.path.read_bytes()), contentType="audio/mpeg",
                     tool="fixture", license="fixture")
        (directory / "assets.json").write_text(json.dumps({"assets": [entry]}), encoding="utf-8")
        self.manifest = dict(slug="demo-test", revision=1, sections=[
            dict(part=1, groups=[dict(documents=[dict(kind="audio", assetRef=self.path.name)])]),
        ])
        self.prepared = prepare(self.manifest, self.root)
        server = ThreadingHTTPServer(("127.0.0.1", 0), ContentStub)
        self.server = server
        server.uploads = server.publishes = 0
        server.fail_upload = False
        server.digest = None
        server.staged = set()
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        self.addCleanup(server.server_close)
        self.addCleanup(worker.join)
        self.addCleanup(server.shutdown)
        self.client = Client(f"http://127.0.0.1:{server.server_port}")
        self.client.token = self.client.post("/ms/v1/identity/login", {})["accessToken"]

    def test_dry_run_and_two_seed_runs(self):
        self.assertIn("validated", seed(self.client, *self.prepared, True))
        self.assertEqual((len(self.server.staged), self.server.uploads, self.server.publishes), (0, 0, 0))
        self.assertIn(": published", seed(self.client, *self.prepared, False))
        self.assertIn(": already published", seed(self.client, *self.prepared, False))
        self.assertEqual((len(self.server.staged), self.server.uploads, self.server.publishes), (1, 1, 1))
        self.manifest["title"] = "changed at same revision"
        with self.assertRaisesRegex(ApiError, "HTTP 409"):
            seed(self.client, *self.prepared, False)

    def test_resume_after_failed_upload(self):
        self.server.fail_upload = True
        with self.assertRaisesRegex(ApiError, "HTTP 503"):
            seed(self.client, *self.prepared, False)
        self.assertEqual((len(self.server.staged), self.server.publishes), (1, 0))
        seed(self.client, *self.prepared, False)
        self.assertEqual((len(self.server.staged), self.server.uploads, self.server.publishes), (1, 1, 1))

    def test_rejects_tampered_asset(self):
        self.path.write_bytes(b"different bytes")
        with self.assertRaisesRegex(ValueError, "Asset metadata mismatch"):
            prepare(self.manifest, self.root)
        with self.assertRaisesRegex(ValueError, "Asset changed during seed"):
            seed(self.client, *self.prepared, False)


class SegmentTests(unittest.TestCase):
    def test_all_demo_transcripts(self):
        for manifest in manifests(None):
            audio = [(part, group, doc) for part, group, doc in media_documents(manifest)
                     if doc["kind"] == "audio"]
            self.assertEqual(len(audio), 54)
            for part, group, doc in audio:
                with self.subTest(slug=manifest["slug"], asset=doc["assetRef"]):
                    segments = speech_segments(part, group, doc)
                    if part == 1:
                        self.assertEqual([text[:2] for _, text, _ in segments], ["A.", "B.", "C.", "D."])
                    elif part == 2:
                        self.assertEqual([text[:2] for _, text, _ in segments[1:]], ["A.", "B.", "C."])
                        self.assertGreater(segments[0][2], segments[1][2])
                    else:
                        self.assertEqual([text for _, text, _ in segments[-3:]], [
                            f"Number {q['examPosition']}. {q['prompt']}" for q in group["questions"]
                        ])


if __name__ == "__main__":
    unittest.main()
