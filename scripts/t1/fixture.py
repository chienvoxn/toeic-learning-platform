"""Fixed, local Compose fixtures. Docker output can contain credentials."""
import ctypes
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import time
from contextlib import contextmanager

ROOT = Path(__file__).resolve().parents[2]
OWNER = "io.toeic.fixture.run"
OS_KEYS = {
    "PATH", "SYSTEMROOT", "WINDIR", "USERPROFILE", "HOME", "TEMP", "TMP",
    "TMPDIR", "LOCALAPPDATA", "APPDATA", "PROGRAMDATA", "PATHEXT", "COMSPEC",
    "PROGRAMFILES", "PROGRAMFILES(X86)", "PROGRAMW6432", "ALLUSERSPROFILE",
    "JAVA_HOME", "MAVEN_HOME", "M2_HOME",
}
PG_PASSWORD = "T1_POSTGRES_PASSWORD"
PG = "toeic-t1"
F02 = "toeic-f02-it"
TARGETS = {
    PG: ("docker-compose.t1.yml", {"postgres": 55433}),
    F02: ("tests/f02-integration.compose.yml", {"postgres": 55432, "rabbitmq": 55672}),
}
F02_GROUPS = (
    (("postgres",), (
        ("interaction", "F02InteractionPostgresIT#twoRealTransactionsCommitWithOneInsertAndOneNoOp", False),
    )),
    (("rabbitmq",), (
        ("assessment", "F02RabbitPublisherIT#routedBrokerAckMarksTheRow", False),
        ("assessment", "F02RabbitPublisherIT", True),
    )),
    (("postgres", "rabbitmq"), (
        ("assessment", "F02OutboxRetryIT", True),
        ("interaction", "F02InteractionPostgresIT#duplicateWireDeliveriesFromTheRetryHandoffCommitOneActivity", True),
    )),
)


class Rejected(Exception):
    pass


def require(condition, message):
    if not condition:
        raise Rejected(message)


@contextmanager
def lock(path):
    try:
        path.mkdir(mode=0o700)
    except FileExistsError:
        raise Rejected("Fixture lock already exists.")
    try:
        yield
    finally:
        path.rmdir()


def free_port(port):
    with socket.socket() as probe:
        if os.name == "nt":
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        try:
            probe.bind(("127.0.0.1", port))
        except OSError:
            raise Rejected(f"Loopback port {port} is unavailable.")


def check_ram():
    if os.name == "nt":
        class MemoryStatus(ctypes.Structure):
            _fields_ = [("length", ctypes.c_uint32), ("load", ctypes.c_uint32),
                        ("total", ctypes.c_uint64), ("available", ctypes.c_uint64),
                        ("remaining", ctypes.c_uint64 * 5)]

        status = MemoryStatus()
        status.length = ctypes.sizeof(status)
        require(ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)),
                "Cannot check available RAM.")
        available = status.available
    elif sys.platform == "darwin":
        stats = subprocess.check_output(["vm_stat"], text=True)
        page_size = int(re.search(r"page size of (\d+)", stats).group(1))
        available = page_size * sum(map(int, re.findall(r"Pages (?:free|inactive|speculative):\s+(\d+)", stats)))
    else:
        stats = Path("/proc/meminfo").read_text()
        available = int(re.search(r"^MemAvailable:\s+(\d+)", stats, re.MULTILINE).group(1)) * 1024
    require(available >= 500 * 2**20, "Less than 500 MiB available RAM.")


class Fixture:
    def __init__(self, project):
        self.project = project
        self.compose_file, self.ports = TARGETS[project]
        self.env = {key: value for key, value in os.environ.items() if key.upper() in OS_KEYS}
        self.env["COMPOSE_DISABLE_ENV_FILE"] = "true"
        self.network = f"{project}_default"

    def docker(self, *args, timeout=30):
        result = subprocess.run(
            ["docker", "--context", "default", *args], cwd=ROOT, env=self.env,
            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout,
        )
        if result.returncode:
            if "corrupted shared library" in result.stderr.lower():
                raise Rejected("Docker reported a corrupted shared library. Stop and notify Orchestrator.")
            raise Rejected(f"Docker {args[0]} failed (exit {result.returncode}).")
        return result.stdout.strip()

    def ids(self, kind, *filters):
        command = ("container", "ls", "-a") if kind == "container" else (kind, "ls")
        args = [arg for item in filters for arg in ("--filter", item)]
        id_flags = ("--quiet",) if kind == "volume" else ("--quiet", "--no-trunc")
        return self.docker(*command, *id_flags, *args).splitlines()

    def preflight(self):
        for project in TARGETS:
            label = f"label=com.docker.compose.project={project}"
            for kind in ("container", "network", "volume"):
                require(not self.ids(kind, label), f"Compose project {project} already exists.")
        for service, port in self.ports.items():
            require(not self.ids("container", f"name=^/{self.project}-{service}-1$"),
                    f"Container name for {service} already exists.")
            free_port(port)
        require(not self.ids("network", f"name=^{self.network}$"), "Fixture network name already exists.")

    def compose_up(self, directory, token, services):
        check_ram()
        images = {"postgres": "postgres:17-alpine", "rabbitmq": "rabbitmq:3.13-management-alpine"}
        for service in services:
            try:
                self.docker("image", "inspect", "--format", "{{.Id}}", images[service])
            except Rejected:
                raise Rejected(f"Cannot inspect local image {images[service]}; no pull attempted.")
        self.preflight()
        overlay = directory / "labels.json"
        overlay.write_text(json.dumps({
            "services": {service: {"labels": {OWNER: token}} for service in self.ports},
            "networks": {"default": {"name": self.network, "labels": {OWNER: token}}},
        }), encoding="utf-8")
        empty_env = directory / "compose.empty"
        empty_env.write_text("", encoding="utf-8")
        self.docker(
            "compose", "-p", self.project, "--project-directory", str(ROOT),
            "--env-file", str(empty_env), "-f", str(ROOT / self.compose_file),
            "-f", str(overlay), "create", "--no-build", "--pull", "never",
            "--no-recreate", *services, timeout=60,
        )
        containers, networks = self.owned(token)
        require(len(containers) == len(services) and len(networks) == 1,
                "Fixture resources do not match the current run.")
        self.docker("container", "start", *containers)
        deadline = time.monotonic() + 120
        pending = set(containers)
        while pending and time.monotonic() < deadline:
            for resource in tuple(pending):
                status = self.docker("container", "inspect", "--format",
                                     "{{.State.Status}} {{.State.Health.Status}}", resource)
                if status == "running healthy":
                    pending.remove(resource)
                else:
                    require(status == "running starting", "Fixture container is unhealthy or has stopped.")
            if pending:
                time.sleep(1)
        require(not pending, "Fixture health check timed out.")

    def owned(self, token):
        require(re.fullmatch(r"[0-9a-f]{32}", token), "Invalid fixture run ID.")
        project_label = "com.docker.compose.project"
        service_label = "com.docker.compose.service"
        fmt = ('[{{json .Id}},{{json .Name}},{{json .Config.Labels}}]',
               '[{{json .Id}},{{json .Name}},{{json .Labels}}]')
        owned = []
        for kind, projection in zip(("container", "network"), fmt):
            verified = []
            for resource in self.ids(kind, f"label={project_label}={self.project}", f"label={OWNER}={token}"):
                row = self.docker(kind, "inspect", "--format", projection, resource)
                identity, name, labels = json.loads(row)
                require(identity == resource and labels.get(project_label) == self.project
                        and labels.get(OWNER) == token, "Fixture ownership does not match.")
                if kind == "container":
                    service = labels.get(service_label)
                    require(service in self.ports and name == f"/{self.project}-{service}-1",
                            "Unexpected fixture container name or service.")
                else:
                    require(name == self.network and labels.get("com.docker.compose.network") == "default",
                            "Unexpected fixture network.")
                verified.append(resource)
            owned.append(verified)
        return owned

    def cleanup(self, token):
        containers, networks = self.owned(token)
        for resource in containers:
            self.docker("container", "stop", resource)
            self.docker("container", "rm", resource)
        for resource in networks:
            self.docker("network", "rm", resource)
        self.preflight()


def pg(action, base):
    fixture = Fixture(PG)
    checkout = hashlib.sha256(os.fsencode(ROOT)).hexdigest()[:20]
    state = base / f"pg-{checkout}"
    run_id = state / "run-id"
    if action == "down":
        require(state.is_dir() and not state.is_symlink() and run_id.is_file(),
                "No fixture owned by this checkout.")
        fixture.cleanup(run_id.read_text(encoding="ascii"))
        shutil.rmtree(state)
        print("PostgreSQL fixture removed; port 55433 is free.")
        return

    fixture.preflight()
    require(not state.exists(), "Fixture state already exists; use pg down first.")
    state.mkdir(mode=0o700)
    token = secrets.token_hex(16)
    password = secrets.token_hex(32)
    run_id.write_text(token, encoding="ascii")
    password_file = state / "password"
    password_file.write_text(password, encoding="ascii")
    fixture.env[PG_PASSWORD] = password
    try:
        fixture.compose_up(state, token, ("postgres",))
    except (Rejected, OSError, subprocess.SubprocessError, KeyboardInterrupt):
        fixture.cleanup(token)
        shutil.rmtree(state)
        raise
    print("PostgreSQL ready at jdbc:postgresql://127.0.0.1:55433/<db> (user t1).")
    print(f"Password file: {password_file}")


def f02(base):
    maven = shutil.which("mvn")
    require(maven, "Maven (mvn) is required on PATH.")
    fixture = Fixture(F02)
    for services, tests in F02_GROUPS:
        fixture.preflight()
        token = secrets.token_hex(16)
        fixture.env.update(
            F02_POSTGRES_PASSWORD=secrets.token_hex(32),
            F02_RABBIT_PASSWORD=secrets.token_hex(32),
            F02_RETRY_QUEUE="f02.retry." + secrets.token_hex(16),
        )
        with tempfile.TemporaryDirectory(prefix="f02-", dir=base) as path:
            try:
                fixture.compose_up(Path(path), token, services)
                for service, selector, faults in tests:
                    check_ram()
                    args = [maven, "-B", "-f", f"{service}-service/pom.xml", f"-Dtest={selector}",
                            "-Dtoeic.f02.it=true"]
                    if faults:
                        args.append("-Dtoeic.f02.faults=true")
                    args.extend(("-DargLine=-Xmx256m", "test"))
                    print(f"Running {selector}", flush=True)
                    result = subprocess.run(args, cwd=ROOT, env=fixture.env, capture_output=True,
                                            text=True, encoding="utf-8", errors="replace")
                    summaries = re.findall(r"Tests run: \d+, Failures: \d+, Errors: \d+, Skipped: \d+",
                                           result.stdout)
                    if summaries:
                        print(summaries[-1], flush=True)
                    require(result.returncode == 0 and summaries
                            and re.fullmatch(r"Tests run: [1-9]\d*, Failures: 0, Errors: 0, Skipped: 0",
                                             summaries[-1]), f"F02 failed or skipped tests: {selector}.")
            finally:
                fixture.cleanup(token)


def main(argv):
    try:
        require(argv in (["pg", "up"], ["pg", "down"], ["f02", "run"]),
                "Allowed commands: pg up, pg down, f02 run.")
        parent = Path(os.environ["LOCALAPPDATA"]) if os.name == "nt" else Path.home()
        base = parent / ".toeic-t1-fixtures"
        base.mkdir(mode=0o700, exist_ok=True)
        require(not base.is_symlink() and (os.name == "nt" or base.stat().st_mode & 0o077 == 0),
                "Fixture state directory must be private.")
        with lock(base / "active"):
            if argv[0] == "pg":
                pg(argv[1], base)
            else:
                f02(base)
        return 0
    except (Rejected, OSError, subprocess.SubprocessError, KeyboardInterrupt) as error:
        detail = str(error) if isinstance(error, Rejected) else type(error).__name__
        print(f"T1 fixture rejected: {detail}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
