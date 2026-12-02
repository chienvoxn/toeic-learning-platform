import unittest

from check_compose_env_wiring import EXAMPLE_VAR, wiring_errors, youtube_errors


class ComposeEnvWiringTest(unittest.TestCase):
    def test_missing_service_wiring_fails_even_when_another_service_uses_variable(self):
        model = {"services": {"content-service": {}, "other": {
            "environment": {"YOUTUBE_API_KEY": "${YOUTUBE_API_KEY:-}"},
        }}}
        errors = wiring_errors(
            model, {"YOUTUBE_API_KEY"}, {"content-service": {"YOUTUBE_API_KEY"}}, "${YOUTUBE_API_KEY:-}",
        )
        self.assertEqual(errors, ["content-service: YOUTUBE_API_KEY is not passed through from .env.example"])

    def test_resolves_optional_example_and_detects_unused_variable(self):
        example = set(EXAMPLE_VAR.findall("# LISTENING_CAP=5\nUNUSED=\n"))
        model = {"services": {"content-service": {"environment": {"LISTENING_CAP": "${LISTENING_CAP:-5}"}}}}
        self.assertEqual(
            wiring_errors(model, example, {"content-service": {"LISTENING_CAP"}}, "${LISTENING_CAP:-5}"),
            [".env.example: UNUSED has no Compose interpolation"],
        )

    def test_undocumented_spring_variable_requires_wiring(self):
        self.assertEqual(
            wiring_errors({"services": {"content-service": {}}}, set(), {"content-service": {"DB_URL"}}, ""),
            ["content-service: DB_URL has no environment wiring"],
        )

    def test_youtube_canary_and_absent_key_fail(self):
        environment = {"LISTENING_YOUTUBE_ENABLED": "false"}
        model = {"services": {"content-service": {"environment": environment}}}
        self.assertTrue(youtube_errors(model))
        environment["YOUTUBE_API_KEY"] = "canary"
        self.assertTrue(youtube_errors(model))
        environment["YOUTUBE_API_KEY"] = ""
        self.assertFalse(youtube_errors(model))
        environment["LISTENING_YOUTUBE_ENABLED"] = "true"
        self.assertTrue(youtube_errors(model))
