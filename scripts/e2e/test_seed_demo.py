import io
import unittest
from contextlib import redirect_stdout
from unittest.mock import Mock, patch

import seed_demo


class DemoSeedTests(unittest.TestCase):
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
