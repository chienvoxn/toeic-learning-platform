import copy
import contextlib
from datetime import datetime, timedelta, timezone
import io
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from urllib.parse import urlsplit

import compose

smoke_spec = importlib.util.spec_from_file_location(
    "listening_runtime_smoke", compose.ROOT / "tests/listening_runtime_smoke.py")
smoke = importlib.util.module_from_spec(smoke_spec)
smoke_spec.loader.exec_module(smoke)


def model():
    services = {"gateway": {"image": compose.IMAGE}, "rabbitmq": {}}
    for name in compose.FULL:
        services[f"{name}-service"] = {"build": {}}
        services[f"{name}-db"] = {}
    for name, service in services.items():
        service["networks"] = {"default": {}}
        service["volumes"] = [{"type": "volume", "source": source, "target": target}
                              for target, source in compose.MOUNTS.get(name, {}).items()]
        if name in compose.PORTS:
            target, published = compose.PORTS[name]
            service["ports"] = [{"target": target, "published": published,
                                 "host_ip": "127.0.0.1", "protocol": "tcp"}]
    services["content-service"]["environment"] = {**compose.FIXED, "YOUTUBE_API_KEY": ""}
    services["chatbot-service"]["environment"] = {"CHATBOT_LLM_MODE": "fake", "GEMINI_API_KEY": ""}
    return {"name": compose.PROJECT, "services": services,
            "volumes": {volume: {"name": f"{compose.PROJECT}_{volume}"}
                        for mounts in compose.MOUNTS.values() for volume in mounts.values()},
            "networks": {"default": {"name": f"{compose.PROJECT}_default"}}}


class SafetyTests(unittest.TestCase):
    def test_external_chat_model_override_preserves_fake_mode_and_validates_effective_model(self):
        with tempfile.TemporaryDirectory() as directory:
            stack = compose.Stack(Path(directory).resolve(), False)
            with patch.object(stack, "docker", return_value=""):
                stack.init()
            base = stack.env_file.read_bytes()
            stack.env_file.write_bytes(base + b"GEMINI_CHAT_MODEL=gemini-3.5-flash\n")
            stack.load()
            self.assertEqual(stack.env["GEMINI_CHAT_MODEL"], "gemini-3.5-flash")
            self.assertEqual(stack.env["CHATBOT_LLM_MODE"], "fake")
            config = model()
            with self.assertRaisesRegex(compose.Rejected, "Wrong effective GEMINI_CHAT_MODEL"):
                compose.validate_config(config, stack.env)
            config["services"]["chatbot-service"]["environment"]["GEMINI_CHAT_MODEL"] = "gemini-3.5-flash"
            compose.validate_config(config, stack.env)

            for invalid in (b"", b"models/gemini", b"gemini flash", b"${OTHER}"):
                with self.subTest(invalid=invalid):
                    stack.env_file.write_bytes(base + b"GEMINI_CHAT_MODEL=" + invalid + b"\n")
                    with self.assertRaisesRegex(compose.Rejected, "Invalid GEMINI_CHAT_MODEL"):
                        stack.load()

    def test_full_waits_for_chatbot_health_and_minimal_keeps_its_inventory(self):
        for minimal, count in ((False, 16), (True, 8)):
            with self.subTest(minimal=minimal):
                stack = compose.Stack(Path("unused"), minimal)
                self.assertEqual(len(stack.apps) + len(stack.databases) + 1, count)
                self.assertEqual("chatbot-db" in stack.databases, not minimal)
                self.assertNotIn("chatbot-db", stack.flyway_databases)
                if minimal:
                    self.assertEqual(stack.apps, [
                        "identity-service", "content-service", "interaction-service", "gateway",
                    ])
                with patch.object(stack, "containers", return_value={}), patch.object(stack, "build"), \
                        patch.object(stack, "flags", return_value={
                            "listening": "true", "youtube": "false", "youtubeKeyPresent": False,
                        }), patch.object(stack, "compose") as docker, patch.object(stack, "ready"), \
                        patch.object(stack, "media_space"), contextlib.redirect_stdout(io.StringIO()):
                    stack.up(model()["services"])
                chatbot_calls = [call.args for call in docker.call_args_list if "chatbot-service" in call.args]
                self.assertEqual(chatbot_calls, [] if minimal else [
                    ("up", "-d", "--no-deps", "--wait", "--wait-timeout", "120", "chatbot-service"),
                ])

    def test_reject_mismatched_chatbot_provider_settings(self):
        env = {**compose.FIXED, "YOUTUBE_API_KEY": ""}
        for key, value in (("CHATBOT_LLM_MODE", "gemini"), ("GEMINI_API_KEY", "canary")):
            with self.subTest(key=key):
                config = model()
                config["services"]["chatbot-service"]["environment"][key] = value
                with self.assertRaisesRegex(compose.Rejected, "Unsafe Chatbot provider settings"):
                    compose.validate_config(config, env)

    def test_live_chatbot_requires_gemini_mode_and_matching_key(self):
        config = model()
        key = "fixture-gemini-token"
        env = {**compose.FIXED, "YOUTUBE_API_KEY": "", "GEMINI_API_KEY": key}
        chatbot = config["services"]["chatbot-service"]["environment"]
        chatbot.update(CHATBOT_LLM_MODE="gemini", GEMINI_API_KEY=key)
        projection = compose.validate_config(config, env)
        self.assertEqual(projection["chatbot"], "Gemini configured")
        self.assertNotIn(key, json.dumps(projection))
        for mode, configured_key in (("fake", key), ("auto", key), ("gemini", ""), ("gemini", "other")):
            with self.subTest(mode=mode):
                chatbot.update(CHATBOT_LLM_MODE=mode, GEMINI_API_KEY=configured_key)
                with self.assertRaisesRegex(compose.Rejected, "Unsafe Chatbot provider settings"):
                    compose.validate_config(config, env)

    def test_external_gemini_key_is_redacted_in_config_dry_run_logs_and_docker_errors(self):
        key = "AQ.fixture-gemini_token"
        for external_value in ("", key):
            with self.subTest(key_present=bool(external_value)), tempfile.TemporaryDirectory() as directory:
                stack = compose.Stack(Path(directory), False)
                with patch.object(stack, "docker", return_value=""):
                    stack.init()
                with stack.env_file.open("a", encoding="utf-8") as env_file:
                    env_file.write(f"GEMINI_API_KEY={external_value}\n")
                stack.load()
                mode = "gemini" if external_value else "fake"
                self.assertEqual(stack.env["CHATBOT_LLM_MODE"], mode)
                self.assertTrue(stack.env["GEMINI_API_KEY"] == external_value)
                config = model()
                config["services"]["chatbot-service"]["environment"].update(
                    CHATBOT_LLM_MODE=mode, GEMINI_API_KEY=external_value)
                with patch.object(stack, "compose", side_effect=[json.dumps(config)] * 2 + [external_value]), \
                        patch.object(stack, "containers"), contextlib.redirect_stdout(io.StringIO()) as output:
                    compose.run(compose.arguments(["config"]), stack)
                    compose.run(compose.arguments(["config", "--dry-run"]), stack)
                    stack.logs("chatbot-service")
                self.assertEqual(output.getvalue().count(compose.CHATBOT_MODES[mode]), 2)
                self.assertTrue(key not in output.getvalue())
                if external_value:
                    self.assertIn("[redacted]", output.getvalue())
                    failure = subprocess.CompletedProcess([], 1, b"", external_value.encode())
                    with patch.object(compose.subprocess, "run", return_value=failure), \
                            self.assertRaises(compose.Rejected) as error:
                        stack.compose("up", "chatbot-service")
                    self.assertTrue(key not in str(error.exception))
                    self.assertIn("[redacted]", str(error.exception))

    def test_invalid_gemini_key_diagnostics_do_not_echo_values(self):
        token = "fixture-gemini-token"
        cases = [
            ('"' + token + '"', "disallowed quote at position 1 (length 22)"),
            ("'" + token + "'", "disallowed quote at position 1 (length 22)"),
            (token + " ", "disallowed whitespace at position 21 (length 21)"),
            (token + "\t", "disallowed whitespace at position 21 (length 21)"),
            (token + "\ré", "disallowed whitespace at position 21 (length 22)"),
            (token + "\x00", "disallowed control character at position 21 (length 21)"),
            (token + "é", "disallowed non-ASCII character at position 21 (length 21)"),
            (token[:-1], "length 19 is outside 20-256"),
            ("x" * 257, "length 257 is outside 20-256"),
        ]
        cases.extend((token + char, "disallowed symbol at position 21 (length 21)")
                     for char in "$`:=;\\#&|<>*?/()[]{}!")
        with tempfile.TemporaryDirectory() as directory:
            stack = compose.Stack(Path(directory).resolve(), False)
            with patch.object(stack, "docker", return_value=""):
                stack.init()
            base = stack.env_file.read_bytes()
            for index, (value, reason) in enumerate(cases):
                with self.subTest(case=index):
                    stack.env_file.write_bytes(base + f"GEMINI_API_KEY={value}\r\n".encode("utf-8"))
                    self.assert_gemini_config_rejected(stack, reason, value, token)
            second = "AQ.another-fixture-key"
            stack.env_file.write_bytes(base + f"GEMINI_API_KEY={token}\nGEMINI_API_KEY={second}\n".encode())
            self.assert_gemini_config_rejected(stack, "Duplicate GEMINI_API_KEY lines", token, second)

    def assert_gemini_config_rejected(self, stack, reason, *values):
        with patch.object(compose, "private_directory", return_value=stack.directory), \
                patch.object(compose, "locked", return_value=contextlib.nullcontext()), \
                patch.object(compose.Stack, "docker") as docker, \
                contextlib.redirect_stdout(io.StringIO()) as stdout, \
                contextlib.redirect_stderr(io.StringIO()) as stderr:
            self.assertEqual(compose.main(["config"]), 1)
        docker.assert_not_called()
        self.assertIn(reason, stderr.getvalue())
        for line in (stdout.getvalue() + stderr.getvalue()).splitlines():
            for value in values:
                self.assertTrue(value not in line, "Gemini fixture leaked in CLI output")

    def test_refresh_chatbot_rebuilds_and_ingests_only_chatbot(self):
        stack = compose.Stack(Path("unused"), False)
        services = model()["services"]
        with patch.object(stack, "containers") as inspect, patch.object(stack, "build") as build, \
                patch.object(stack, "compose", return_value="summary\n") as docker, \
                contextlib.redirect_stdout(io.StringIO()) as output:
            stack.refresh_chatbot(services)
        build.assert_called_once_with("chatbot-service")
        self.assertEqual(inspect.call_count, 2)
        self.assertEqual([call.args for call in docker.call_args_list], [
            ("up", "-d", "--no-deps", "--wait", "--wait-timeout", "120", "chatbot-service"),
            ("exec", "-T", "chatbot-service", "uv", "run", "--no-sync", "python",
             "scripts/ingest_knowledge.py"),
        ])
        self.assertEqual(output.getvalue(), "summary\n")
        with self.assertRaises(compose.Rejected):
            compose.arguments(["--minimal", "refresh-chatbot"])

    def test_reject_unsafe_command_before_docker(self):
        cases = (["down", "-v"], ["stop", "--volumes"], ["up", "-d", "-v"],
                 ["-p", "toeic-microservices-mvp", "stop"], ["--env-file", "fake", "stop"],
                 ["-f", "fake", "stop"], ["exec", "content-service", "sh"],
                 ["--target", "http://127.0.0.1:8088", "--dry-run", "stop"],
                 ["-Minimal", "build", "assessment-service"])
        for argv in cases:
            with self.subTest(argv=argv), patch.object(compose, "private_directory") as directory:
                with contextlib.redirect_stderr(io.StringIO()):
                    try:
                        self.assertNotEqual(compose.main(argv), 0)
                    except SystemExit as error:
                        self.assertNotEqual(error.code, 0)
                directory.assert_not_called()

    def test_reject_wrong_interpolated_project_port_mount_and_image(self):
        env = {**compose.FIXED, "YOUTUBE_API_KEY": ""}
        baseline = model()
        self.assertEqual(compose.validate_config(baseline, env)["project"], compose.PROJECT)
        variants = [copy.deepcopy(baseline) for _ in range(4)]
        variants[0]["name"] = "toeic-microservices-mvp"
        variants[1]["services"]["gateway"]["ports"][0]["published"] = "8088"
        variants[2]["services"]["content-service"]["volumes"][0]["type"] = "bind"
        variants[3]["services"]["gateway"]["image"] = "toeic-gateway:production"
        for variant in variants:
            with self.assertRaises(compose.Rejected):
                compose.validate_config(variant, env)

    def test_reject_runtime_target_even_if_model_is_correct(self):
        baseline = {"Config": {"Image": compose.IMAGE, "Labels": {"com.docker.compose.project": compose.PROJECT,
                                                                  "com.docker.compose.service": "gateway"}},
                    "HostConfig": {"PortBindings": {"8088/tcp": [{"HostIp": "127.0.0.1", "HostPort": "18088"}]}},
                    "State": {"Running": True},
                    "Mounts": []}
        baseline["NetworkSettings"] = {"Ports": copy.deepcopy(baseline["HostConfig"]["PortBindings"])}
        service = model()["services"]["gateway"]
        compose.validate_container(baseline, "gateway", service)
        variants = [copy.deepcopy(baseline) for _ in range(4)]
        variants[0]["Config"]["Labels"]["com.docker.compose.project"] = "toeic-microservices-mvp"
        variants[1]["NetworkSettings"]["Ports"]["8088/tcp"][0]["HostPort"] = "8088"
        variants[2]["Mounts"].append({"Type": "bind", "Destination": "/demo"})
        variants[3]["Config"]["Image"] = "toeic-gateway:production"
        for variant in variants:
            with self.assertRaises(compose.Rejected):
                compose.validate_container(variant, "gateway", service)

    def test_inherited_canaries_are_not_passed_to_docker(self):
        canaries = {key: "canary" for key in (*compose.SECRET_KEYS, *compose.FIXED, "YOUTUBE_API_KEY",
                                               "COMPOSE_PROJECT_NAME", "COMPOSE_FILE", "COMPOSE_ENV_FILES",
                                               "LISTENING_MEDIA_HOST_DIR", "GEMINI_API_KEY", "CHATBOT_LLM_MODE")}
        with tempfile.TemporaryDirectory() as directory, patch.dict(os.environ, canaries):
            stack = compose.Stack(Path(directory), False)
            with patch.object(stack, "docker", return_value=""):
                stack.init()
            stack.load()
            self.assertNotIn("canary", stack.env.values())
            self.assertEqual(stack.env["YOUTUBE_API_KEY"], "")
            self.assertEqual(stack.env["LISTENING_YOUTUBE_ENABLED"], "false")
            self.assertEqual(stack.env["COMPOSE_DISABLE_ENV_FILE"], "true")
            self.assertEqual(stack.prefix.count("-f"), 2)
            self.assertIn(str(Path(directory) / "e2e.env"), stack.prefix)
            with patch.object(stack, "compose", return_value="\n".join(stack.secrets)), contextlib.redirect_stdout(
                    io.StringIO()) as output:
                stack.logs("content-service")
            self.assertTrue(all(secret not in output.getvalue() for secret in stack.secrets))

    def test_init_refuses_existing_volume(self):
        with tempfile.TemporaryDirectory() as directory:
            stack = compose.Stack(Path(directory), False)
            with patch.object(stack, "docker", return_value="toeic-e2e_content_data"):
                with self.assertRaises(compose.Rejected):
                    stack.init()
            self.assertEqual(list(Path(directory).iterdir()), [])

    def test_smoke_rejects_non_e2e_target_and_arbitrary_commands(self):
        with patch.object(smoke, "compose") as command, contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as error:
                smoke.local_main(["--local", "--base-url", "http://127.0.0.1:8088"])
            self.assertEqual(error.exception.code, 2)
            command.assert_not_called()

        for argv in (["smoke-sql", "identity-db", "DELETE FROM identity_users"],
                     ["smoke-internal", "fixture", "/admin"],
                     ["smoke-logs", "assertions", "assessment-service"]):
            with self.subTest(argv=argv), self.assertRaises(compose.Rejected):
                compose.arguments(argv)

    def test_smoke_sql_validates_target_before_fixture_update(self):
        args = compose.arguments(["smoke-sql", "identity-db",
                                  "SELECT count(*) FROM flyway_schema_history WHERE version='4' AND success"])
        for message in ("Wrong container project", "Wrong active port", "Wrong runtime mount"):
            with self.subTest(message=message), tempfile.TemporaryDirectory() as directory:
                stack = compose.Stack(Path(directory), False)
                with patch.object(stack, "load"), patch.object(stack, "config", return_value=({}, {})), \
                        patch.object(stack, "containers", side_effect=compose.Rejected(message)), \
                        patch.object(stack, "sql") as sql:
                    with self.assertRaises(compose.Rejected):
                        compose.run(args, stack)
                    sql.assert_not_called()

    def test_r15_restores_after_failing_or_interrupted_disabled_checks(self):
        for error in (smoke.CheckFailed("forced R15 failure"), KeyboardInterrupt()):
            with self.subTest(error=type(error).__name__), \
                    patch.object(smoke, "CHECKS", smoke.CHECKS[-3:]), \
                    patch.object(smoke, "ListeningSmoke") as test, \
                    patch.object(smoke, "restore_listening") as restore, contextlib.redirect_stdout(io.StringIO()):
                test.return_value.r15.side_effect = error
                if isinstance(error, KeyboardInterrupt):
                    with self.assertRaises(KeyboardInterrupt):
                        smoke.run_checks(None, local=True)
                else:
                    self.assertEqual(smoke.run_checks(None, local=True), 1)
                    test.return_value.r30.assert_called_once()
                restore.assert_called_once()

    def test_diagnostics_hide_youtube_and_fixture_canaries(self):
        canaries = {"YOUTUBE_API_KEY": "youtube-secret-canary",
                    "SMOKE_LEARNER_PASSWORD": "fixture-secret-canary"}
        with patch.dict(os.environ, canaries), \
                patch.object(smoke, "compose", return_value=" ".join(canaries.values())), \
                contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(smoke.failure_logs(), 0)
        self.assertEqual(output.getvalue(), "[REDACTED] [REDACTED]\n")

    def test_internal_probe_stdin_preserves_lf_on_windows(self):
        stack = compose.Stack(Path("unused"), False)
        with patch.object(compose.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = b""
            run.return_value.stderr = b""
            stack.compose("exec", stdin="canary\n")
        self.assertEqual(run.call_args.kwargs["input"], b"canary\n")

    def test_checkout_dotenv_canary_is_ignored_by_config_check(self):
        if not shutil.which("docker"):
            self.skipTest("docker unavailable")
        probe = subprocess.run(["docker", "compose", "version"], capture_output=True)
        if probe.returncode != 0:
            self.skipTest("docker unavailable")

        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            checkout = root / "checkout"
            external = root / "external"
            (checkout / "scripts" / "e2e" / "import").mkdir(parents=True)
            external.mkdir()

            for name in ("docker-compose.yml", "docker-compose.e2e.yml"):
                shutil.copy2(compose.ROOT / name, checkout / name)
            shutil.copy2(compose.ROOT / "scripts" / "e2e" / "compose.py",
                         checkout / "scripts" / "e2e" / "compose.py")
            shutil.copy2(compose.ROOT / "scripts" / "e2e" / "import" / "synthetic-registry.json",
                         checkout / "scripts" / "e2e" / "import" / "synthetic-registry.json")

            canary_lines = [f"{key}=CANARY-{key}" for key in
                            (*compose.SECRET_KEYS, "YOUTUBE_API_KEY", "GEMINI_API_KEY", "CHATBOT_LLM_MODE")]
            (checkout / ".env").write_text("\n".join(canary_lines) + "\n", encoding="utf-8")

            env_values = {**compose.FIXED, "ALLOW_DEMO_PLAN_CHANGE": "true",
                          **{key: f"{index:064x}" for index, key in enumerate(compose.SECRET_KEYS, start=1)}}
            (external / "e2e.env").write_text(
                "".join(f"{key}={value}\n" for key, value in env_values.items()),
                encoding="utf-8",
            )
            (external / "accounts.json").write_text("[]\n", encoding="utf-8")

            script = (
                "import json, sys; from pathlib import Path; "
                "from unittest.mock import patch; "
                "sys.path.insert(0, str(Path(sys.argv[1]) / 'scripts' / 'e2e')); "
                "import compose; "
                "stack = compose.Stack(Path(sys.argv[2]), False); "
                "stack.load(); "
                "stack.compose('config', '--quiet'); "
                "_, projection = stack.config()\n"
                # Config-only test: never inspect the running E2E stack.
                "with patch.object(stack, 'containers'):\n"
                "    compose.run(compose.arguments(['config-check']), stack)\n"
                "print('PROJECTION=' + json.dumps(projection, sort_keys=True))"
            )
            cli = [sys.executable, "-c", script, str(checkout), str(external)]
            result = subprocess.run(
                cli,
                cwd=checkout,
                capture_output=True,
                text=True,
                timeout=60,
            )
            combined = result.stdout + result.stderr
            self.assertEqual(result.returncode, 0, combined)
            self.assertIn("E2E config-check: PASS", result.stdout)
            self.assertNotIn("CANARY-", combined)
            self.assertIn('"project": "toeic-e2e"', result.stdout)
            self.assertIn('"chatbot": "degraded (fake LLM, no Gemini key)"', result.stdout)

            dotted_key = "AQ.compose-fixture_token"
            with (external / "e2e.env").open("a", encoding="utf-8") as env_file:
                env_file.write(f"GEMINI_API_KEY={dotted_key}\n")
            result = subprocess.run(cli, cwd=checkout, capture_output=True, text=True, timeout=60)
            combined = result.stdout + result.stderr
            self.assertTrue(dotted_key not in combined, "Gemini fixture leaked in Compose output")
            self.assertEqual(result.returncode, 0, combined)
            self.assertIn("E2E config-check: PASS", result.stdout)
            self.assertIn('"chatbot": "Gemini configured"', result.stdout)

    def test_load_ignores_stale_or_missing_registry_in_e2e_env_and_uses_repo_file(self):
        expected_registry = json.dumps(
            json.loads((compose.ROOT / "scripts" / "e2e" / "import" / "synthetic-registry.json").read_text(
                encoding="utf-8")),
            separators=(",", ":"),
        )
        stale_registry = '{"entries":[{"sourceId":"synthetic-demo","revision":"1.0.0","legacy":true}]}'
        base_values = {
            **compose.FIXED,
            "ALLOW_DEMO_PLAN_CHANGE": "true",
            **{key: f"{index:064x}" for index, key in enumerate(compose.SECRET_KEYS, start=1)},
        }
        cases = (
            ("stale_value", {**base_values, "IMPORT_SYNTHETIC_REGISTRY_JSON": stale_registry}),
            ("missing_key", {k: v for k, v in base_values.items() if k != "IMPORT_SYNTHETIC_REGISTRY_JSON"}),
        )
        for label, env_values in cases:
            with self.subTest(case=label), tempfile.TemporaryDirectory() as directory:
                external = Path(directory).resolve()
                (external / "e2e.env").write_text(
                    "".join(f"{key}={value}\n" for key, value in env_values.items()),
                    encoding="utf-8",
                )
                (external / "accounts.json").write_text("[]\n", encoding="utf-8")
                stack = compose.Stack(external, False)
                stack.load()
                self.assertEqual(stack.env["IMPORT_SYNTHETIC_REGISTRY_JSON"], expected_registry)
                self.assertEqual(stack.env["IMPORT_SYNTHETIC_REGISTRY_JSON"], compose._SYNTHETIC_REGISTRY_JSON)
                self.assertNotEqual(stack.env["IMPORT_SYNTHETIC_REGISTRY_JSON"], stale_registry)

        env = {**compose.FIXED, "YOUTUBE_API_KEY": ""}
        drifted = model()
        drifted["services"]["content-service"]["environment"]["IMPORT_SYNTHETIC_REGISTRY_JSON"] = stale_registry
        with self.assertRaisesRegex(compose.Rejected, r"^Wrong effective IMPORT_SYNTHETIC_REGISTRY_JSON\.$"):
            compose.validate_config(drifted, env)

    def test_load_still_rejects_invalid_other_fixed_or_secret_keys_in_e2e_env(self):
        base_values = {
            **compose.FIXED,
            "ALLOW_DEMO_PLAN_CHANGE": "true",
            **{key: f"{index:064x}" for index, key in enumerate(compose.SECRET_KEYS, start=1)},
        }
        other_fixed_keys = [key for key in compose.FIXED if key != "IMPORT_SYNTHETIC_REGISTRY_JSON"]
        self.assertTrue(other_fixed_keys)

        for key in other_fixed_keys:
            for label, mutated in (
                (f"wrong_{key}", {**base_values, key: "tampered"}),
                (f"missing_{key}", {k: v for k, v in base_values.items() if k != key}),
            ):
                with self.subTest(case=label), tempfile.TemporaryDirectory() as directory:
                    external = Path(directory).resolve()
                    (external / "e2e.env").write_text(
                        "".join(f"{k}={v}\n" for k, v in mutated.items()),
                        encoding="utf-8",
                    )
                    (external / "accounts.json").write_text("[]\n", encoding="utf-8")
                    stack = compose.Stack(external, False)
                    with self.assertRaisesRegex(compose.Rejected, r"^Invalid e2e\.env\.$"):
                        stack.load()

        with self.subTest(case="bad_secret"), tempfile.TemporaryDirectory() as directory:
            external = Path(directory).resolve()
            bad_secret = {**base_values, compose.SECRET_KEYS[0]: "not-64-hex"}
            (external / "e2e.env").write_text(
                "".join(f"{k}={v}\n" for k, v in bad_secret.items()),
                encoding="utf-8",
            )
            (external / "accounts.json").write_text("[]\n", encoding="utf-8")
            with self.assertRaisesRegex(compose.Rejected, r"^Invalid e2e\.env\.$"):
                compose.Stack(external, False).load()

        with self.subTest(case="duplicate_registry_key"), tempfile.TemporaryDirectory() as directory:
            external = Path(directory).resolve()
            lines = [f"{k}={v}\n" for k, v in base_values.items()]
            lines.append("IMPORT_SYNTHETIC_REGISTRY_JSON={\"entries\":[]}\n")
            (external / "e2e.env").write_text("".join(lines), encoding="utf-8")
            (external / "accounts.json").write_text("[]\n", encoding="utf-8")
            with self.assertRaisesRegex(compose.Rejected, r"Unexpected or duplicate variable in e2e\.env\."):
                compose.Stack(external, False).load()

    def test_synthetic_registry_file_matches_backend_loader_schema_and_metadata_a(self):
        registry_path = compose.ROOT / "scripts" / "e2e" / "import" / "synthetic-registry.json"

        def no_duplicate_keys(pairs):
            result = {}
            for key, value in pairs:
                self.assertNotIn(key, result, f"Duplicate JSON key: {key}")
                result[key] = value
            return result

        data = json.loads(registry_path.read_text(encoding="utf-8"), object_pairs_hook=no_duplicate_keys)
        self.assertEqual(set(data.keys()), {"entries"})
        entries = data["entries"]
        self.assertIsInstance(entries, list)
        self.assertGreaterEqual(len(entries), 1)

        allowed_fields = {
            "sourceId", "revision", "kind", "licenseSpdx", "licenseTextSha256",
            "attributionRequired", "allowedResourceKinds", "thirdPartyPolicy",
            "approvalRef", "approvedAt", "name", "url", "retrievedAt", "attributionText",
        }
        seen_keys = set()
        for entry in entries:
            self.assertIsInstance(entry, dict)
            self.assertTrue(set(entry.keys()).issubset(allowed_fields))
            self.assertEqual(entry["kind"], "SYNTHETIC_TEST")
            self.assertNotIn("@", entry["sourceId"])
            self.assertNotIn("@", entry["revision"])
            key = f"{entry['sourceId']}@{entry['revision']}"
            self.assertNotIn(key, seen_keys)
            seen_keys.add(key)
            self.assertRegex(entry["licenseTextSha256"], r"^[0-9a-fA-F]{64}$")
            self.assertIsInstance(entry["attributionRequired"], bool)
            self.assertTrue(entry["allowedResourceKinds"])

        demo = next(e for e in entries if e["sourceId"] == "synthetic-demo" and e["revision"] == "1.0.0")
        # Immutable / existing fields must remain unchanged per spec
        self.assertEqual(demo["kind"], "SYNTHETIC_TEST")
        self.assertEqual(demo["licenseSpdx"], "CC0-1.0")
        self.assertEqual(demo["licenseTextSha256"],
                         "878114746a10a5d6c2c38f865b293b37d6b1807564a17b846d3d018312345678")
        self.assertFalse(demo["attributionRequired"])
        self.assertEqual(demo["allowedResourceKinds"], ["EXAM"])
        self.assertEqual(demo["thirdPartyPolicy"], "DENY")
        self.assertEqual(demo["approvalRef"], "E2E-SYNTHETIC-DEMO")
        self.assertEqual(demo["approvedAt"], "2026-01-01T00:00:00Z")

        # Metadata-A fields
        self.assertEqual(demo["name"], "Synthetic E2E Demo Dataset")
        self.assertEqual(demo["url"], "https://example.com/synthetic-demo")
        self.assertEqual(demo["retrievedAt"], "2025-12-20T03:00:00Z")
        self.assertEqual(demo["attributionText"], "Synthetic E2E fixture (CC0-1.0) - khong phai du lieu that")

        # Backend SourceApprovalRegistryLoader field constraints
        for field, max_len in (("name", 200), ("url", 2048), ("attributionText", 2000)):
            val = demo[field]
            self.assertTrue(isinstance(val, str) and val.strip())
            self.assertLessEqual(len(val), max_len)
            self.assertFalse(any(ord(ch) < 32 or 127 <= ord(ch) <= 159 for ch in val))

        parsed_url = urlsplit(demo["url"])
        self.assertIn(parsed_url.scheme.lower(), ("http", "https"))
        self.assertTrue(parsed_url.hostname)
        self.assertIsNone(parsed_url.username)
        self.assertIsNone(parsed_url.password)

        approved_at = datetime.fromisoformat(demo["approvedAt"].replace("Z", "+00:00"))
        retrieved_at = datetime.fromisoformat(demo["retrievedAt"].replace("Z", "+00:00"))
        self.assertLessEqual(retrieved_at, datetime.now(timezone.utc) + timedelta(minutes=5))
        self.assertNotEqual(retrieved_at, approved_at)

        compact = json.dumps(data, separators=(",", ":"))
        self.assertNotIn("\n", compact)
        self.assertNotIn("\r", compact)
        self.assertEqual(compose._SYNTHETIC_REGISTRY_JSON, compact)


if __name__ == "__main__":
    unittest.main()
