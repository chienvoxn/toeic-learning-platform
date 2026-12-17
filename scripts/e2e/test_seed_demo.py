import io
import json
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from unittest.mock import Mock, patch
from zipfile import ZipFile

import seed_demo


class DemoSeedTests(unittest.TestCase):
    def test_compose_cli_reports_seed_rejection_without_traceback(self):
        code = """
import runpy
import sys
import types

def fail(**kwargs):
    from compose import Rejected
    raise Rejected("gateway unavailable")

sys.modules["seed_demo"] = types.SimpleNamespace(run=fail)
sys.argv = ["compose.py", "seed-demo"]
runpy.run_path("compose.py", run_name="__main__")
"""
        result = subprocess.run([sys.executable, "-c", code], cwd=seed_demo.DATA.parent,
                                capture_output=True, text=True, check=False)
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stderr.strip(), "E2E: gateway unavailable")

    def test_dry_run_never_opens_accounts_or_gateway(self):
        with patch.object(seed_demo, "private_directory") as directory, \
                patch.object(seed_demo, "Api") as gateway, redirect_stdout(io.StringIO()) as output:
            seed_demo.run(dry_run=True)
        directory.assert_not_called()
        gateway.assert_not_called()
        self.assertIn("Dry run", output.getvalue())

    def test_paginated_results_use_server_page_size(self):
        api = seed_demo.Api()
        api.call = Mock(side_effect=[{"items": ["a", "b"], "size": 2, "total": 3},
                                     {"items": ["c"], "size": 2, "total": 3}])
        self.assertEqual(list(api.pages("/examples?q=test", "token")), ["a", "b", "c"])
        self.assertEqual([c.args[1] for c in api.call.call_args_list],
                         ["/examples?q=test&page=0&size=50", "/examples?q=test&page=1&size=50"])

    def test_existing_public_deck_is_not_written(self):
        deck = {"deckId": "id", "title": "Demo Meeting", "description": seed_demo.FIXTURE,
                "status": "ACTIVE", "visibility": "PUBLIC"}
        card = seed_demo.card_input(seed_demo.rows("meeting.csv")[0])
        api = Mock()
        api.pages.return_value = iter([deck])
        api.get.return_value = {"deck": deck, "cards": [card]}
        seed = seed_demo.Seed(api, {"admin": "token"})
        self.assertEqual(seed.ensure_deck("admin", deck["title"], "PUBLIC", [card]), deck)
        api.post.assert_not_called()
        api.call.assert_not_called()

    def test_curated_system_cards_are_complete_and_unique(self):
        for file in ("hr.csv", "meeting.csv"):
            cards = [seed_demo.card_input(row) for row in seed_demo.rows(file)]
            self.assertEqual(len(cards), 20)
            self.assertEqual(len({card["englishWord"].casefold() for card in cards}), 20)
            for card in cards:
                self.assertTrue(all(card.values()))
                self.assertNotIn("?", card["ipa"])
                self.assertFalse(card["vietnameseMeaning"].isascii())

    def test_account_sheet_writes_credentials_without_printing_them(self):
        account = {"email": "demo@example.test", "role": "LEARNER", "password": "fixture-only"}
        with patch.object(seed_demo, "safe_write") as write, redirect_stdout(io.StringIO()) as output:
            seed_demo.write_account_sheet(seed_demo.Path.home() / "demo-test-sheet.md",
                                          {"fixture": (account, "token-only")})
        content = write.call_args.args[1]
        self.assertIn("fixture-only", content)
        self.assertNotIn("token-only", content)
        self.assertEqual(output.getvalue(), "")

    def test_import_preview_reuses_saved_job(self):
        api = Mock()
        job_id = "00000000-0000-4000-8000-000000000001"
        api.get.return_value = {"importId": job_id, "state": "VALIDATED"}
        seed = seed_demo.Seed(api, {"teacher-a": "token"})
        with tempfile.TemporaryDirectory() as directory, redirect_stdout(io.StringIO()):
            receipt = seed_demo.Path(directory) / "import.json"
            fixture_id = str(seed_demo.uuid5(seed_demo.NAMESPACE_URL, seed_demo.FIXTURE))
            receipt.write_text(json.dumps({"fixture": fixture_id, "importId": job_id}), encoding="utf-8")
            self.assertEqual(seed.import_preview(receipt)["exam package previews ready"], 1)
        api.call.assert_not_called()
        self.assertTrue(api.get.call_args.args[0].endswith(f"{job_id}/preview"))

    def test_import_preview_replaces_stale_job_after_preview_returns_gone(self):
        api = Mock()
        old_id = "00000000-0000-4000-8000-000000000001"
        new_id = "00000000-0000-4000-8000-000000000002"
        old_preview = f"{seed_demo.IMPORTS}/{old_id}/preview"
        api.get.side_effect = [
            {"importId": old_id, "state": "VALIDATED"},
            seed_demo.ApiError("GET", old_preview, 410),
            {},
        ]
        api.call.return_value = {"importId": new_id, "state": "VALIDATED"}
        seed = seed_demo.Seed(api, {"teacher-a": "token"})
        with tempfile.TemporaryDirectory() as directory, redirect_stdout(io.StringIO()):
            assets = seed_demo.Path(directory)
            package = assets / "valid_demo_package_v5.zip"
            with ZipFile(package, "w") as archive:
                archive.writestr("manifest.json", "{}")
            replacement = seed_demo.exam_package(package, old_id)
            self.assertNotEqual(replacement, package.read_bytes())
            self.assertEqual(replacement, seed_demo.exam_package(package, old_id))
            with ZipFile(io.BytesIO(replacement)) as archive:
                self.assertEqual(archive.read("manifest.json"), b"{}")
            receipt = assets / "import.json"
            fixture_id = str(seed_demo.uuid5(seed_demo.NAMESPACE_URL, seed_demo.FIXTURE))
            receipt.write_text(json.dumps({"fixture": fixture_id, "importId": old_id}), encoding="utf-8")
            with patch.object(seed_demo, "ASSETS", assets):
                self.assertEqual(seed.import_preview(receipt)["exam package previews ready"], 1)
            self.assertEqual(json.loads(receipt.read_text(encoding="utf-8"))["importId"], new_id)
        api.call.assert_called_once()
        api.get.assert_called_with(f"{seed_demo.IMPORTS}/{new_id}/preview", "token")

    def test_ready_upload_resumes_without_reading_media_again(self):
        api = Mock()
        media_id = "00000000-0000-4000-8000-000000000002"
        api.get.return_value = {"mediaId": media_id, "status": "READY"}
        seed = seed_demo.Seed(api, {})
        with tempfile.TemporaryDirectory() as directory:
            receipt = seed_demo.Path(directory) / "media.txt"
            receipt.write_text(media_id + "\n", encoding="utf-8")
            self.assertEqual(seed.listening_upload(receipt, "Demo Test", "unavailable.mp4", "token"), media_id)
        api.post.assert_not_called()
        api.call.assert_not_called()
