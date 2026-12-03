import copy
import contextlib
import io
import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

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
    return {"name": compose.PROJECT, "services": services,
            "volumes": {volume: {"name": f"{compose.PROJECT}_{volume}"}
                        for mounts in compose.MOUNTS.values() for volume in mounts.values()},
            "networks": {"default": {"name": f"{compose.PROJECT}_default"}}}


class SafetyTests(unittest.TestCase):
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
                                               "LISTENING_MEDIA_HOST_DIR")}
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

            canary_lines = [f"{key}=CANARY-{key}" for key in (*compose.SECRET_KEYS, "YOUTUBE_API_KEY")]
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
                "sys.path.insert(0, str(Path(sys.argv[1]) / 'scripts' / 'e2e')); "
                "import compose; "
                "stack = compose.Stack(Path(sys.argv[2]), False); "
                "stack.load(); "
                "_, projection = stack.config(); "
                "compose.run(compose.arguments(['config-check']), stack); "
                "print('PROJECTION=' + json.dumps(projection, sort_keys=True))"
            )
            result = subprocess.run(
                [sys.executable, "-c", script, str(checkout), str(external)],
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


if __name__ == "__main__":
    unittest.main()
