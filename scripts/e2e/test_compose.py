import copy
import contextlib
import io
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import compose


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


if __name__ == "__main__":
    unittest.main()
