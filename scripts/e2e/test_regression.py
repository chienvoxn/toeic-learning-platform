import contextlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

import compose

sys.path.insert(0, str(compose.ROOT / "tests"))
import _compose as regression
import test_quota_concurrency as quota
from test_compose import model


ATTEMPT = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"


class RegressionTests(unittest.TestCase):
    def test_local_gateway_rejects_demo_for_all_four_scripts_at_import(self):
        for script in regression.SCRIPTS:
            for override in ({"GATEWAY_URL": "http://127.0.0.1:8088"},
                             {"COMPOSE_PROJECT_NAME": "toeic-microservices-mvp"}):
                with self.subTest(script=script, override=override):
                    result = subprocess.run(
                        [sys.executable, str(compose.ROOT / "tests" / script)],
                        env={**os.environ, "TOEIC_E2E": "1", "GATEWAY_URL": regression.LOCAL_URL,
                             "COMPOSE_PROJECT_NAME": compose.PROJECT, **override},
                        capture_output=True, text=True, timeout=5,
                    )
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn("Expected", result.stderr)

    def test_legacy_and_local_dispatch(self):
        with patch.object(regression.subprocess, "run", return_value=Mock(returncode=0, stdout="ok")) as run:
            with patch.dict(os.environ, {}, clear=True):
                self.assertEqual(regression.gateway_url(), "http://localhost:8088")
                self.assertEqual(regression.compose("ps", e2e=("ps-running",)), "ok")
                self.assertEqual(run.call_args.args[0], ["docker", "compose", "ps"])
            with patch.dict(os.environ, {"TOEIC_E2E": "1"}, clear=True):
                self.assertEqual(regression.gateway_url(), regression.LOCAL_URL)
                self.assertEqual(regression.compose("ps", e2e=("ps-running",)), "ok")
                self.assertEqual(run.call_args.args[0], [sys.executable, str(regression.WRAPPER), "ps-running"])

    def test_regression_runner_blocks_zero_exit_with_skip_and_omits_raw_output(self):
        def results(command, **kwargs):
            script = Path(command[-1]).name
            cases = regression.SCRIPTS[script]
            if script == "smoke.py":
                output = "\n".join(f"PASS: {case}" for case in cases[:-3] + cases[-2:])
                output += "\nSKIP: self-enroll disabled; premium remains protected"
            elif script == "test_quota_concurrency.py":
                output = "\n".join(f"PASS: {case}" for case in cases)
            else:
                output = "\n".join(f"{case} PASS: detail" for case in cases)
            return Mock(stdout=output, stderr="accessToken=CANARY_TOKEN", returncode=0)

        output = io.StringIO()
        with patch.dict(os.environ, {"TOEIC_E2E": "1"}, clear=True), \
                patch.object(regression, "preflight"), patch.object(regression.time, "sleep") as sleep, \
                patch.object(regression.subprocess, "run", side_effect=results), contextlib.redirect_stdout(output):
            self.assertEqual(regression.run_regressions(), 1)
        self.assertIn('"demo PRO entitlement unlocks premium quiz": "SKIPPED"', output.getvalue())
        self.assertNotIn("CANARY_TOKEN", output.getvalue())
        self.assertEqual([call.args for call in sleep.call_args_list], [(65,), (65,), (65,)])

    def test_quota_registration_failure_does_not_include_body(self):
        for body in ({"accessToken": "CANARY_TOKEN"}, '{"accessToken":"CANARY_TOKEN"}'):
            with self.subTest(body_type=type(body)), patch.object(quota, "preflight"), \
                    patch.object(quota, "request", return_value=(403, body)):
                with self.assertRaises(AssertionError) as error:
                    quota.main()
                self.assertEqual(str(error.exception), "Register failed: 403")

    def test_allowlist_rejects_extra_arguments_and_wrong_targets(self):
        for argv in (["qa-read-database", ATTEMPT + "'"], ["qa-assessment-state", ATTEMPT, "SELECT 1"],
                     ["mq-queues", "--vhost", "other"], ["ps-running", "gateway"],
                     ["logs", "--since", "5m", "assessment-service"], ["logs", "--since",
                      "2026-12-02T12:00:00Z", "identity-service"], ["svc-stop", "gateway"],
                     ["svc-start", "identity-service"], ["config-check", "not-allowed"]):
            with self.subTest(argv=argv), contextlib.redirect_stderr(io.StringIO()), \
                    patch.object(compose, "private_directory") as directory:
                try:
                    self.assertNotEqual(compose.main(argv), 0)
                except SystemExit as error:
                    self.assertNotEqual(error.code, 0)
                directory.assert_not_called()

    def test_named_queries_only_execute_fixed_read_only_sql(self):
        for action, (db, _) in compose.QA_SQL.items():
            with self.subTest(action=action), contextlib.redirect_stdout(io.StringIO()):
                stack = Mock()
                stack.config.return_value = ({}, {})
                stack.compose.return_value = "{}"
                compose.run(compose.arguments([action, ATTEMPT]), stack)
                stack.containers.assert_called_once_with({}, ("gateway", db), active=True)
                args = stack.compose.call_args.args
                self.assertEqual(args[:7], ("exec", "-T", db, "psql", "-X", "-A", "-t"))
                self.assertTrue(args[-1].startswith("BEGIN READ ONLY; "))
                self.assertTrue(args[-1].endswith("; ROLLBACK;"))
                self.assertIn("'" + ATTEMPT + "'::uuid", args[-1])

    def test_service_mutations_validate_gateway_and_use_fixed_arguments(self):
        for action, expected, timeout in (
            ("svc-stop", ("stop", "rabbitmq"), 45),
            ("svc-start", ("start", "--wait", "--wait-timeout", "60", "rabbitmq"), 65),
        ):
            with self.subTest(action=action):
                stack = Mock()
                stack.config.return_value = ({}, {})
                stack.containers.return_value = {"gateway": {"State": {"Running": False}}}
                args = compose.arguments([action, "rabbitmq"])
                with self.assertRaises(compose.Rejected):
                    compose.run(args, stack)
                stack.compose.assert_not_called()
                stack.containers.return_value["gateway"]["State"]["Running"] = True
                compose.run(args, stack)
                stack.containers.assert_called_with({}, ("gateway", "rabbitmq"))
                stack.compose.assert_called_once_with(*expected, timeout=timeout)

    def test_http_preflight_requires_live_gateway_and_isolated_plan_flag(self):
        stack = Mock()
        stack.config.return_value = ({}, {})
        stack.containers.return_value = {"membership-service": {"Config": {"Env": []}}}
        args = compose.arguments(["ps-running"])
        with self.assertRaises(compose.Rejected):
            compose.run(args, stack)
        stack.containers.assert_called_once_with({}, ("gateway", "membership-service"), active=True)
        stack.compose.assert_not_called()

    def test_config_check_is_quiet_and_uses_only_external_fixture_env(self):
        with tempfile.TemporaryDirectory() as directory:
            private = Path(directory).resolve() / "private"
            checkout = Path(directory).resolve() / "checkout"
            private.mkdir()
            checkout.mkdir()
            canary = "CHECKOUT_CANARY"
            (checkout / ".env").write_text(f"GATEWAY_PORT={canary}\n")
            values = {**compose.FIXED, **dict.fromkeys(compose.SECRET_KEYS, "a" * 64)}
            env_file = private / "e2e.env"
            env_file.write_text("".join(f"{key}={value}\n" for key, value in values.items()))
            (private / "accounts.json").write_text("[]")
            output = io.StringIO()

            def docker(command, **kwargs):
                self.assertEqual(kwargs["env"]["GATEWAY_PORT"], "18088")
                self.assertNotIn(canary, kwargs["env"].values())
                if command[1] == "compose":
                    self.assertEqual(command[command.index("--env-file") + 1], str(env_file))
                    self.assertEqual(command[command.index("-p") + 1], compose.PROJECT)
                raw = json.dumps(model()).encode() if command[-2:] == ["--format", "json"] else b""
                if command[-2:] == ["config", "--quiet"]:
                    raw = canary.encode()
                return Mock(returncode=0, stdout=raw, stderr=b"")

            with patch.object(compose, "ROOT", checkout), \
                    patch.dict(os.environ, {"GATEWAY_PORT": canary, "CANARY": canary}), \
                    patch.object(compose.subprocess, "run", side_effect=docker) as call, \
                    contextlib.redirect_stdout(output):
                compose.run(compose.arguments(["config-check"]), compose.Stack(private, False))
            self.assertEqual(call.call_args.args[0][-2:], ["config", "--quiet"])
            self.assertEqual(output.getvalue(), "E2E config-check: PASS\n")

    def test_logs_filter_secrets_and_keep_retry_marker(self):
        stack = compose.Stack(Path("."), False)
        stack.secrets = ["FIXTURE_CANARY"]
        timestamp = "2026-12-02T12:00:00+07:00"
        argv = ["logs", "--since", timestamp, "assessment-service"]
        logs = ("plain FIXTURE_CANARY\nSet-Cookie: CANARY_COOKIE\naccessToken=CANARY_TOKEN\n"
                "Event broker unavailable; retry next poll: RuntimeException\n")
        output = io.StringIO()
        with patch.object(stack, "load"), patch.object(stack, "config", return_value=({}, {})), \
                patch.object(stack, "containers"), patch.object(stack, "compose", return_value=logs) as call, \
                contextlib.redirect_stdout(output):
            compose.run(compose.arguments(argv), stack)
        call.assert_called_once_with("logs", "--no-color", "--since", timestamp, "assessment-service")
        self.assertNotIn("CANARY", output.getvalue())
        self.assertIn("retry next poll: RuntimeException", output.getvalue())


if __name__ == "__main__":
    unittest.main()
