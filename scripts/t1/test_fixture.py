from pathlib import Path
import socket
import tempfile
import unittest
from unittest.mock import patch

from fixture import F02, OWNER, PG, Fixture, Rejected, f02, main


class FixtureSafetyTest(unittest.TestCase):
    def test_rejects_extra_arguments_before_docker(self):
        for args in (["pg", "up", "--project-name", "toeic-e2e"],
                     ["pg", "down", "-v"], ["f02", "run", "postgres"], ["e2e", "up"]):
            with self.subTest(args=args), patch.object(Fixture, "docker") as docker:
                self.assertEqual(main(args), 1)
                docker.assert_not_called()

    def test_rejects_occupied_ports(self):
        for project, port in ((PG, 55433), (F02, 55432), (F02, 55672)):
            with self.subTest(port=port), socket.socket() as listener:
                listener.bind(("127.0.0.1", 0))
                occupied = listener.getsockname()[1]
                listener.listen()
                fixture = Fixture(project)
                service = next(service for service, number in fixture.ports.items() if number == port)
                fixture.ports = {**fixture.ports, service: occupied}
                with patch.object(fixture, "ids", return_value=[]):
                    with self.assertRaisesRegex(Rejected, f"port {occupied}"):
                        fixture.preflight()

    def test_rejects_existing_project_on_any_resource(self):
        for project in (PG, F02):
            for kind in ("container", "network", "volume"):
                with self.subTest(project=project, kind=kind):
                    fixture = Fixture(project)
                    with patch.object(fixture, "ids", side_effect=lambda resource, label: (
                        ["existing"] if resource == kind and label.endswith("=" + project) else []
                    )):
                        with self.assertRaisesRegex(Rejected, f"project {project} already exists"):
                            fixture.preflight()

    def test_rejects_existing_container_name_without_project_label(self):
        for project in (PG, F02):
            fixture = Fixture(project)
            with self.subTest(project=project), patch.object(
                fixture, "ids", side_effect=lambda _, query: ["existing"] if query.startswith("name=") else []
            ):
                with self.assertRaisesRegex(Rejected, "Container name"):
                    fixture.preflight()

    def test_rejects_existing_network_name_without_project_label(self):
        fixture = Fixture(PG)
        with patch.object(fixture, "ids", side_effect=lambda kind, query: (
            ["existing"] if kind == "network" and query.startswith("name=") else []
        )):
            with self.assertRaisesRegex(Rejected, "network name"):
                fixture.preflight()

    def test_cleanup_rejects_foreign_target_before_any_mutation(self):
        token = "a" * 32
        for project, actual_token, name, identity in (
            ("toeic-e2e", token, "/toeic-t1-postgres-1", "id"),
            (PG, "b" * 32, "/toeic-t1-postgres-1", "id"),
            (PG, token, "/toeic-microservices-mvp-postgres-1", "id"),
            (PG, token, "/toeic-t1-postgres-1", "other-id"),
        ):
            with self.subTest(project=project, token=actual_token, name=name, identity=identity):
                fixture = Fixture(PG)
                response = (
                    f'["{identity}","{name}",{{"com.docker.compose.project":"{project}",'
                    f'"{OWNER}":"{actual_token}","com.docker.compose.service":"postgres"}}]'
                )
                with patch.object(fixture, "ids", return_value=["id"]), patch.object(
                    fixture, "docker", return_value=response
                ) as docker:
                    with self.assertRaises(Rejected):
                        fixture.cleanup(token)
                    self.assertEqual(docker.call_count, 1)
                    self.assertEqual(docker.call_args.args[:2], ("container", "inspect"))

    def test_up_uses_explicit_empty_env_and_local_images_only(self):
        fixture = Fixture(PG)
        with tempfile.TemporaryDirectory() as directory, patch("fixture.check_ram"), patch.object(
            fixture, "preflight"
        ), patch.object(fixture, "owned", return_value=(["id"], ["network"])), patch.object(
            fixture, "docker", return_value="running healthy"
        ) as docker:
            fixture.compose_up(Path(directory), "a" * 32, ("postgres",))
            args = docker.call_args_list[1].args
            self.assertEqual(args[:3], ("compose", "-p", PG))
            self.assertEqual(fixture.env["COMPOSE_DISABLE_ENV_FILE"], "true")
            self.assertEqual(Path(args[args.index("--env-file") + 1]).read_bytes(), b"")
            self.assertEqual(args[args.index("--pull") + 1], "never")

    def test_f02_runs_documented_selectors_and_fault_flags_in_order(self):
        expected = (
            ("interaction", "F02InteractionPostgresIT#twoRealTransactionsCommitWithOneInsertAndOneNoOp", False),
            ("assessment", "F02RabbitPublisherIT#routedBrokerAckMarksTheRow", False),
            ("assessment", "F02RabbitPublisherIT", True),
            ("assessment", "F02OutboxRetryIT", True),
            ("interaction", "F02InteractionPostgresIT#duplicateWireDeliveriesFromTheRetryHandoffCommitOneActivity", True),
        )
        maven = str(Path("toolchain", "bin", "mvn.cmd").resolve())
        with tempfile.TemporaryDirectory() as directory, patch("fixture.shutil.which", return_value=maven), patch(
            "fixture.check_ram"
        ), patch.object(Fixture, "preflight"), patch.object(Fixture, "compose_up") as up, patch.object(
            Fixture, "cleanup"
        ) as cleanup, patch("fixture.subprocess.run") as run, patch("builtins.print"):
            run.return_value.returncode = 0
            run.return_value.stdout = "Tests run: 1, Failures: 0, Errors: 0, Skipped: 0"
            f02(Path(directory))
            self.assertEqual([call.args[-1] for call in up.call_args_list],
                             [("postgres",), ("rabbitmq",), ("postgres", "rabbitmq")])
            self.assertEqual(cleanup.call_count, 3)
            self.assertEqual(run.call_count, len(expected))
            for call, (service, selector, faults) in zip(run.call_args_list, expected):
                args = [maven, "-B", "-f", f"{service}-service/pom.xml", f"-Dtest={selector}",
                        "-Dtoeic.f02.it=true"]
                if faults:
                    args.append("-Dtoeic.f02.faults=true")
                self.assertEqual(call.args[0], args + ["-DargLine=-Xmx256m", "test"])
