"""Shared implementation of the two local E2E entry points (Python 3.9+)."""
import argparse
import contextlib
from datetime import datetime
import getpass
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import stat
import subprocess
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener
from uuid import UUID, uuid4

ROOT = Path(__file__).resolve().parents[2]
PROJECT = "toeic-e2e"
GATEWAY = "http://127.0.0.1:18088"
IMAGE = "toeic-gateway:e2e"
FLYWAY_CONTEXTS = ("identity", "content", "interaction", "assessment", "membership", "vocabulary")
FULL = (*FLYWAY_CONTEXTS, "chatbot")
MINIMAL = FLYWAY_CONTEXTS[:3]
SECRET_KEYS = ("DB_PASSWORD", "JWT_SECRET", "INTERNAL_SERVICE_KEY", "RABBIT_PASSWORD",
               "LISTENING_MEDIA_SIGNING_KEY", "SMOKE_LEARNER_PASSWORD")
OPTIONAL_SECRET_KEYS = ("GEMINI_API_KEY",)
OPTIONAL_CONFIG_KEYS = ("GEMINI_CHAT_MODEL",)
GEMINI_KEY_INVALID_CHAR = re.compile(r"[^A-Za-z0-9_.-]")
GEMINI_KEY_LENGTH = (20, 256)
CHATBOT_MODES = {"gemini": "Gemini configured", "fake": "degraded (fake LLM, no Gemini key)"}
_SYNTHETIC_REGISTRY_FILE = ROOT / "scripts" / "e2e" / "import" / "synthetic-registry.json"
_SYNTHETIC_REGISTRY_JSON = (
    json.dumps(json.loads(_SYNTHETIC_REGISTRY_FILE.read_text(encoding="utf-8")), separators=(",", ":"))
    if _SYNTHETIC_REGISTRY_FILE.exists()
    else '{"entries":[]}'
)
FIXED = {"GATEWAY_PORT": "18088", "RABBIT_UI_PORT": "15673", "LISTENING_ENABLED": "true",
         "LISTENING_YOUTUBE_ENABLED": "false", "RABBIT_USER": "toeic",
         "IMPORT_EXAM_ENABLED": "true", "IMPORT_ALLOW_SYNTHETIC_SOURCES": "true",
         "IMPORT_SYNTHETIC_REGISTRY_JSON": _SYNTHETIC_REGISTRY_JSON}
OS_KEYS = ("PATH", "SystemRoot", "WINDIR", "USERPROFILE", "HOME", "TEMP", "TMP",
           "DOCKER_HOST", "DOCKER_CONFIG", "DOCKER_CONTEXT", "DOCKER_TLS_VERIFY",
           "DOCKER_CERT_PATH", "PROGRAMDATA", "LOCALAPPDATA", "APPDATA", "PATHEXT", "ProgramFiles", "ProgramW6432",
           "ProgramFiles(x86)", "ComSpec", "SystemDrive")
ROUTES = (
    ("/ms/v1/identity/me", 401),
    ("/ms/v1/contents/quizzes", 200),
    ("/api/v1/interactions/listening/progress/me", 401),
    ("/ms/v1/attempts", 401),
    ("/api/v1/memberships/me", 401),
    ("/ms/v1/vocabulary/decks", 401),
)
MOUNTS = {
    **{f"{name}-db": {"/var/lib/postgresql/data": f"{name}_data"} for name in FULL},
    "rabbitmq": {"/var/lib/rabbitmq": "rabbit_data"},
    "content-service": {
        "/var/toeic/media": "content_media",
        "/var/toeic/listening": "listening_media",
        "/var/toeic/import-staging": "import_staging",
    },
}
PORTS = {"gateway": ("8088", "18088"), "rabbitmq": ("15672", "15673")}
LESSONS = "/ms/v1/contents/listening/lessons"
UUID_PATTERN = r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"

QA_SQL = {
    "qa-read-database": ("assessment-db", """
        SELECT json_build_object(
            'status', a.status,
            'correct', a.correct_count,
            'graded', a.graded_at IS NOT NULL,
            'snapshotCorrect', (
                SELECT count(*) FROM attempt_questions q
                WHERE q.attempt_id = a.attempt_id AND q.selected_choice = q.correct_choice
            ),
            'outboxCount', (
                SELECT count(*) FROM event_outbox e
                WHERE e.aggregate_id = a.attempt_id AND e.event_type = 'AttemptGraded'
            )
        ) FROM attempts a WHERE a.attempt_id = '{attempt_id}'::uuid"""),
    "qa-assessment-state": ("assessment-db", """
        SELECT json_build_object(
            'status', a.status, 'correct', a.correct_count, 'graded', a.graded_at IS NOT NULL,
            'outbox', (SELECT COALESCE(json_agg(json_build_object(
                'eventId', e.event_id, 'published', e.published, 'type', e.event_type
            )), '[]'::json) FROM event_outbox e
            WHERE e.aggregate_id = a.attempt_id AND e.event_type = 'AttemptGraded')
        ) FROM attempts a WHERE a.attempt_id = '{attempt_id}'::uuid
    """),
    "qa-activity-rows": ("interaction-db", """
        SELECT COALESCE(json_agg(json_build_object(
            'eventId', event_id, 'attemptId', attempt_id, 'kind', kind
        )), '[]'::json) FROM learning_activities WHERE attempt_id = '{attempt_id}'::uuid
    """),
}
QA_SERVICES = {"interaction-service", "assessment-service", "rabbitmq"}
QA_SINCE = r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,6})?(?:Z|[+-][0-9]{2}:[0-9]{2})"
QA_MQ = {
    "mq-queues": ("list_queues", "name", "messages_ready", "messages_unacknowledged", "consumers"),
    "mq-bindings": ("list_bindings", "source_name", "destination_name", "routing_key"),
}
QA_ACTIONS = (*QA_SQL, *QA_MQ, "ps-running", "svc-stop", "svc-start", "config-check")

SMOKE_SQL = {
    "identity-db": (
        r"SELECT count\(\*\) FROM flyway_schema_history WHERE version='4' AND success",
        r"SELECT role_code FROM identity_role_permissions WHERE permission_code='listening:private:write' ORDER BY role_code",
        rf"WITH updated_user AS \(UPDATE identity_users SET role='(TEACHER|ADMIN)' WHERE user_id='{UUID_PATTERN}' RETURNING user_id\), "
        r"updated_role AS \(UPDATE identity_user_roles SET role_code='\1' WHERE user_id IN "
        r"\(SELECT user_id FROM updated_user\) AND role_code='LEARNER' RETURNING role_code\) SELECT role_code FROM updated_role",
    ),
    "content-db": (
        r"SELECT count\(\*\) FROM flyway_schema_history WHERE version='5' AND success",
        r"SELECT to_regclass\('public\.listening_media'\) IS NOT NULL AND to_regclass\('public\.listening_user_usage'\) IS NOT NULL",
        rf"SELECT action FROM listening_moderation_log WHERE lesson_id='{UUID_PATTERN}' ORDER BY action",
        rf"SELECT video_count, used_bytes FROM listening_user_usage WHERE user_id='{UUID_PATTERN}'",
    ),
}
SMOKE_INTERNAL = (
    'IFS= read -r key; '
    'if [ -n "$key" ]; then set -- --header "X-Service-Key: $key" "$1"; fi; '
    'wget -S -O /dev/null "$@" 2>&1 || :'
)


class RejectRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


OPENER = build_opener(ProxyHandler({}), RejectRedirect())


class Rejected(Exception):
    pass


def require(condition, message):
    if not condition:
        raise Rejected(message)


def safe_write(path, value):
    temporary = path.with_name(path.name + "." + uuid4().hex)
    try:
        with os.fdopen(os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600),
                       "w", encoding="utf-8", newline="\n") as handle:
            handle.write(value)
        temporary.replace(path)
    finally:
        temporary.unlink(missing_ok=True)


@contextlib.contextmanager
def locked(directory):
    with (directory / "e2e.lock").open("a+b") as handle:
        try:
            if os.name == "nt":
                import msvcrt
                handle.seek(0)
                msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(handle.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            raise Rejected("Another E2E operation holds the lock.") from None
        yield


def private_directory():
    parent = Path(os.environ["LOCALAPPDATA"]) if os.name == "nt" else Path.home()
    directory = parent / ("toeic-e2e" if os.name == "nt" else ".toeic-e2e")
    require(directory.resolve() == directory.absolute() and ROOT not in directory.resolve().parents,
            "E2E directory must be outside the checkout and must not be redirected.")
    directory.mkdir(mode=0o700, exist_ok=True)
    if os.name == "nt":
        result = subprocess.run(["whoami.exe", "/user", "/fo", "csv", "/nh"],
                                capture_output=True, text=True, check=True)
        sid = re.search(r"S-1-[\d-]+", result.stdout)
        require(sid, "Could not identify the current Windows user.")
        # Reset inherited permissions before writing secrets. Verify explicit ACLs below.
        result = subprocess.run(["icacls.exe", str(directory), "/inheritance:r", "/grant:r",
                                 f"*{sid.group()}:(OI)(CI)F"], capture_output=True)
        require(result.returncode == 0, "Could not protect the E2E directory.")
        acl_script = ("$ErrorActionPreference='Stop'; "
                      "$acl=Get-Acl -LiteralPath $env:TOEIC_E2E_ACL_PATH; "
                      "$rules=$acl.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier]); "
                      "if (!$acl.AreAccessRulesProtected -or !$rules -or "
                      "($rules | Where-Object { $_.IdentityReference.Value -ne $env:TOEIC_E2E_ACL_SID })) {exit 1}")
        result = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", acl_script],
                                env={**os.environ, "TOEIC_E2E_ACL_PATH": str(directory),
                                     "TOEIC_E2E_ACL_SID": sid.group()}, capture_output=True)
        require(result.returncode == 0, "E2E directory has unexpected Windows permissions.")
    else:
        directory.chmod(0o700)
    return directory


def validate_config(config, env):
    require(config["name"] == PROJECT, "Wrong Compose project.")
    services = config["services"]
    require(set(services) == {"gateway", "rabbitmq"} |
            {f"{name}-{kind}" for name in FULL for kind in ("service", "db")},
            "Unexpected service list.")
    require(services["gateway"]["image"] == IMAGE, "Wrong gateway image.")
    declared_volumes = {volume for mounts in MOUNTS.values() for volume in mounts.values()}
    require(set(config["volumes"]) == declared_volumes, "Unexpected volume list.")
    for key, volume in config["volumes"].items():
        require(volume["name"] == f"{PROJECT}_{key}" and not volume.get("external")
                and not volume.get("driver_opts"), "Wrong volume definition.")
    require(set(config["networks"]) == {"default"} and
            config["networks"]["default"]["name"] == f"{PROJECT}_default" and
            not config["networks"]["default"].get("external"), "Wrong Compose network.")
    for name, service in services.items():
        ports = [(str(p["target"]), str(p["published"]), p.get("host_ip"), p["protocol"])
                 for p in service.get("ports", [])]
        expected_ports = [(*PORTS[name], "127.0.0.1", "tcp")] if name in PORTS else []
        require(ports == expected_ports, f"Wrong port mapping for {name}.")
        mounts = service.get("volumes", [])
        require(len(mounts) == len(MOUNTS.get(name, {})) and
                all(mount["type"] == "volume" for mount in mounts) and
                {m["target"]: m["source"] for m in mounts} == MOUNTS.get(name, {}),
                f"Wrong mount for {name}.")
        require(not any(service.get(key) for key in ("container_name", "volumes_from", "network_mode",
                                                     "privileged", "devices", "env_file")),
                f"Unexpected isolation setting for {name}.")
        require(set(service.get("networks", {})) == {"default"}, f"Wrong network for {name}.")
        if "build" in service and name != "gateway":
            require(service.get("image", f"{PROJECT}-{name}") == f"{PROJECT}-{name}",
                    f"Wrong build image for {name}.")
    content = services["content-service"]["environment"]
    for key in ("LISTENING_ENABLED", "LISTENING_YOUTUBE_ENABLED", "YOUTUBE_API_KEY",
                "IMPORT_SYNTHETIC_REGISTRY_JSON"):
        require(content.get(key) == env[key], f"Wrong effective {key}.")
    chatbot = services["chatbot-service"]["environment"]
    gemini_key = env.get("GEMINI_API_KEY", "")
    mode = "gemini" if gemini_key else "fake"
    require(chatbot.get("CHATBOT_LLM_MODE") == mode and chatbot.get("GEMINI_API_KEY") == gemini_key,
            "Unsafe Chatbot provider settings.")
    if "GEMINI_CHAT_MODEL" in env:
        require(chatbot.get("GEMINI_CHAT_MODEL") == env["GEMINI_CHAT_MODEL"],
                "Wrong effective GEMINI_CHAT_MODEL.")
    return {"project": PROJECT, "gateway": GATEWAY, "rabbitUiPort": 15673, "gatewayImage": IMAGE,
            "chatbot": CHATBOT_MODES[mode],
            "listening": content["LISTENING_ENABLED"],
            "youtube": content["LISTENING_YOUTUBE_ENABLED"], "youtubeKeyPresent": bool(content["YOUTUBE_API_KEY"])}


def validate_container(container, name, service):
    config = container["Config"]
    labels = config["Labels"]
    require(labels.get("com.docker.compose.project") == PROJECT and
            labels.get("com.docker.compose.service") == name, f"Wrong container project/service for {name}.")
    require(config["Image"] == service.get("image", f"{PROJECT}-{name}"), f"Wrong runtime image for {name}.")
    expected_ports = {}
    if name in PORTS:
        target, published = PORTS[name]
        expected_ports[f"{target}/tcp"] = [{"HostIp": "127.0.0.1", "HostPort": published}]
    require((container["HostConfig"]["PortBindings"] or {}) == expected_ports,
            f"Wrong runtime port for {name}.")
    if name in PORTS and container["State"]["Running"]:
        ports = container["NetworkSettings"]["Ports"] or {}
        require({key: value for key, value in ports.items() if value} == expected_ports,
                f"Wrong active port for {name}.")
    mounts = container["Mounts"]
    expected_mounts = {target: f"{PROJECT}_{source}"
                       for target, source in MOUNTS.get(name, {}).items()}
    require(len(mounts) == len(expected_mounts) and all(m["Type"] == "volume" for m in mounts) and
            {m["Destination"]: m["Name"] for m in mounts} == expected_mounts,
            f"Wrong runtime mount for {name}.")


def validate_gemini_key(value):
    if not value:
        return
    length = len(value)
    invalid = GEMINI_KEY_INVALID_CHAR.search(value)
    if invalid:
        char = invalid.group()
        if char in ("'", '"'):
            kind = "quote"
        elif char.isspace():
            kind = "whitespace"
        elif not char.isascii():
            kind = "non-ASCII character"
        elif not char.isprintable():
            kind = "control character"
        else:
            kind = "symbol"
        raise Rejected(f"Invalid GEMINI_API_KEY: disallowed {kind} at position {invalid.start() + 1} "
                       f"(length {length}).")
    minimum, maximum = GEMINI_KEY_LENGTH
    require(minimum <= length <= maximum,
            f"Invalid GEMINI_API_KEY: length {length} is outside {minimum}-{maximum}.")


class Stack:
    def __init__(self, directory, minimal):
        self.directory = directory
        self.env_file = directory / "e2e.env"
        self.accounts = directory / "accounts.json"
        self.contexts = MINIMAL if minimal else FULL
        self.databases = [f"{name}-db" for name in self.contexts]
        self.flyway_databases = [f"{name}-db" for name in self.contexts if name in FLYWAY_CONTEXTS]
        self.apps = [f"{name}-service" for name in self.contexts] + ["gateway"]
        self.env = {key: os.environ[key] for key in OS_KEYS if key in os.environ}
        self.env["COMPOSE_DISABLE_ENV_FILE"] = "true"
        self.secrets = []
        self.prefix = ("compose", "-p", PROJECT, "--project-directory", str(ROOT), "--env-file",
                       str(self.env_file), "-f", str(ROOT / "docker-compose.yml"),
                       "-f", str(ROOT / "docker-compose.e2e.yml"))

    def docker(self, *argv, timeout=90, stdin=None):
        # Giữ LF khi truyền khóa qua stdin cho shell Linux từ máy Windows.
        result = subprocess.run(["docker", *argv], cwd=ROOT, env=self.env,
                                input=stdin.encode("utf-8") if stdin is not None else None,
                                capture_output=True, timeout=timeout)
        stdout = result.stdout.decode("utf-8", errors="replace").replace("\r\n", "\n")
        stderr = result.stderr.decode("utf-8", errors="replace")
        if result.returncode:
            # Compose, shell, and SQL errors can echo input or interpolated secrets.
            if any(message in (stdout + stderr).lower() for message in
                   ("no space left on device", "not enough space on the disk", "disk full")):
                raise Rejected("Docker ran out of disk space. E2E stopped without cleanup.")
            detail = ""
            if argv[0] == "compose" and argv[len(self.prefix)] in ("build", "up"):
                lines = (stderr or stdout).splitlines()
                detail = "\n" + self.redact("\n".join(lines[-12:]))
            raise Rejected(f"Docker operation failed ({argv[0]}, exit {result.returncode}).{detail}")
        return stdout

    def compose(self, *argv, **options):
        return self.docker(*self.prefix, *argv, **options)

    def init(self):
        require(not self.docker("volume", "ls", "--filter", f"name=^{PROJECT}_",
                                "--format", "{{.Name}}").strip(), "Existing E2E volumes; keep their credentials.")
        require(not self.env_file.exists() and not self.env_file.is_symlink(),
                "E2E credentials already exist.")
        if self.accounts.exists():
            require(self.accounts.resolve() == self.accounts and
                    json.loads(self.accounts.read_text(encoding="utf-8")) == [],
                    "An existing accounts file prevents initialization.")
        else:
            require(not self.accounts.is_symlink(), "Unexpected accounts.json path.")
            safe_write(self.accounts, "[]\n")
        values = {**FIXED, "ALLOW_DEMO_PLAN_CHANGE": "true", **{key: secrets.token_hex(32) for key in SECRET_KEYS}}
        safe_write(self.env_file, "".join(f"{key}={value}\n" for key, value in values.items()))

    def load(self):
        require(self.env_file.is_file() and self.env_file.resolve() == self.env_file,
                "Run init first; expected the fixed external e2e.env.")
        values = {}
        # Recognize LF and CRLF without splitting values at other control characters.
        with self.env_file.open(encoding="utf-8", newline="\n") as env_file:
            for line in env_file:
                key, _, value = line.removesuffix("\r\n").removesuffix("\n").partition("=")
                if key == "GEMINI_API_KEY" and key in values:
                    raise Rejected(f"Duplicate GEMINI_API_KEY lines in e2e.env "
                                   f"(lengths {len(values[key])} and {len(value)}).")
                require(key in (*SECRET_KEYS, *OPTIONAL_SECRET_KEYS, *OPTIONAL_CONFIG_KEYS, *FIXED,
                                "ALLOW_DEMO_PLAN_CHANGE")
                        and key not in values,
                        "Unexpected or duplicate variable in e2e.env.")
                values[key] = value
        require(all(key == "IMPORT_SYNTHETIC_REGISTRY_JSON" or values.get(key) == value
                    for key, value in FIXED.items()) and
                all(re.fullmatch(r"[0-9a-f]{64}", values.get(key, "")) for key in SECRET_KEYS),
                "Invalid e2e.env.")
        self.secrets = [values[key] for key in SECRET_KEYS]
        gemini_key = values.get("GEMINI_API_KEY", "")
        validate_gemini_key(gemini_key)
        if "GEMINI_CHAT_MODEL" in values:
            require(re.fullmatch(r"[A-Za-z0-9._-]+", values["GEMINI_CHAT_MODEL"]),
                    "Invalid GEMINI_CHAT_MODEL: use only letters, digits, dots, underscores and hyphens.")
        if gemini_key:
            self.secrets.append(gemini_key)
        require(values.get("ALLOW_DEMO_PLAN_CHANGE", "true") == "true", "Invalid E2E demo plan flag.")
        self.env.update(values, YOUTUBE_API_KEY="", ALLOW_DEMO_PLAN_CHANGE="true",
                        GEMINI_API_KEY=gemini_key, CHATBOT_LLM_MODE="gemini" if gemini_key else "fake",
                        IMPORT_SYNTHETIC_REGISTRY_JSON=_SYNTHETIC_REGISTRY_JSON)
        require(self.accounts.is_file() and self.accounts.resolve() == self.accounts,
                "Missing fixed accounts.json.")
        self.secrets.extend(account["password"]
                            for account in json.loads(self.accounts.read_text(encoding="utf-8")))

    def config(self):
        model = json.loads(self.compose("config", "--format", "json"))
        projection = validate_config(model, self.env)
        return model["services"], projection

    def verify_volumes(self):
        names = self.docker("volume", "ls", "--filter", f"name=^{PROJECT}_",
                            "--format", "{{.Name}}").split()
        if not names:
            return
        expected = {f"{PROJECT}_{key}": key for mounts in MOUNTS.values() for key in mounts.values()}
        for volume in json.loads(self.docker("volume", "inspect", *names)):
            name = volume["Name"]
            labels = volume["Labels"] or {}
            require(name in expected and volume["Driver"] == "local" and not volume["Options"] and
                    labels.get("com.docker.compose.project") == PROJECT and
                    labels.get("com.docker.compose.volume") == expected[name],
                    "Unexpected owner or configuration for an E2E volume.")

    def containers(self, services, required=(), active=False):
        self.verify_volumes()
        ids = self.docker("ps", "-aq", "--filter", f"label=com.docker.compose.project={PROJECT}").split()
        found = {}
        if ids:
            for container in json.loads(self.docker("inspect", *ids)):
                name = container["Config"]["Labels"].get("com.docker.compose.service")
                require(name in services and name not in found, "Unexpected E2E container.")
                validate_container(container, name, services[name])
                found[name] = container
        require(all(name in found and (not active or found[name]["State"]["Running"])
                    for name in required), "Expected E2E target is missing or stopped.")
        return found

    def flags_when_stopped_safe(self, services):
        content = self.containers(services, ("content-service",))["content-service"]
        entries = dict(entry.split("=", 1) for entry in content["Config"]["Env"])
        return (entries.get("LISTENING_ENABLED") == "true" and
                entries.get("LISTENING_YOUTUBE_ENABLED") == "false" and
                entries.get("YOUTUBE_API_KEY") == "")

    def sql(self, db, sql):
        return self.compose("exec", "-T", db, "psql", "-X", "-v", "ON_ERROR_STOP=1",
                            "-U", "toeic", "-d", db.replace("-", "_"), "-tA", stdin=sql).strip()

    def flags(self):
        raw = self.compose("exec", "-T", "content-service", "sh", "-ec",
                           'printf "%s\\n" "$LISTENING_ENABLED" "$LISTENING_YOUTUBE_ENABLED"; '
                           'if [ -n "$YOUTUBE_API_KEY" ]; then echo present; else echo empty; fi').splitlines()
        require(len(raw) == 3 and raw[0] in ("true", "false") and raw[1] in ("true", "false")
                and raw[2] in ("present", "empty"), "Unexpected Content flags.")
        return {"listening": raw[0], "youtube": raw[1], "youtubeKeyPresent": raw[2] == "present"}

    def ready(self, listening=False):
        deadline = time.monotonic() + 300
        routes = ROUTES[:len(self.contexts)] + (((LESSONS, 200),) if listening else ())
        while time.monotonic() < deadline:
            statuses = [http(path)[0] for path, _ in routes]
            if statuses == [status for _, status in routes]:
                try:
                    if all(self.sql(db, "SELECT EXISTS (SELECT 1 FROM flyway_schema_history) "
                                    "AND NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE NOT success);") == "t"
                           for db in self.flyway_databases):
                        return
                except Rejected:
                    pass
            time.sleep(3)
        for service in self.apps:
            self.logs(service)
        raise Rejected(f"Gateway/Flyway readiness timed out. HTTP statuses: {statuses}.")

    def redact(self, output):
        for value in sorted(filter(None, self.secrets), key=len, reverse=True):
            output = output.replace(value, "[redacted]")
        return re.sub(r"eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+", "[redacted]", output)

    def logs(self, service):
        print(self.redact(self.compose("logs", "--no-color", "--tail", "80", service)), end="")

    def build(self, service):
        if os.name == "nt":
            free = subprocess.check_output(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                                            "(Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory"],
                                           text=True, env=self.env)
            ram = int(free.strip()) * 1024
            disk = shutil.disk_usage("C:/").free
        else:
            if Path("/proc/meminfo").exists():
                ram = int(re.search(r"^MemAvailable:\s+(\d+)", Path("/proc/meminfo").read_text(),
                                    re.MULTILINE).group(1)) * 1024
            else:
                stats = subprocess.check_output(["vm_stat"], text=True, env=self.env)
                page_size = int(re.search(r"page size of (\d+)", stats).group(1))
                ram = page_size * sum(map(int, re.findall(r"Pages (?:free|inactive|speculative):\s+(\d+)", stats)))
            disk = shutil.disk_usage(self.directory).free
        print(f"Build {service}: RAM {ram // 2**20} MiB, disk {disk // 2**20} MiB free.", flush=True)
        require(ram >= 500 * 2**20, "Less than 500 MiB RAM free.")
        self.compose("build", service, timeout=3600)

    def media_space(self, reservation, next_file):
        output = self.compose("exec", "-T", "content-service", "df", "-Pk", "/var/toeic/listening")
        usable = int(output.strip().splitlines()[-1].split()[3]) * 1024
        require(usable >= 5 * 2**30 + reservation + next_file, "Insufficient free space on the E2E media mount.")
        print(f"Media usable bytes: {usable}")

    def recreate(self, listening="true", youtube="false", key=""):
        services, _ = self.config()
        self.containers(services, ("gateway", "content-service"), active=True)
        original = {name: self.env[name] for name in ("LISTENING_ENABLED", "LISTENING_YOUTUBE_ENABLED",
                                                      "YOUTUBE_API_KEY")}
        try:
            self.env.update(LISTENING_ENABLED=listening, LISTENING_YOUTUBE_ENABLED=youtube, YOUTUBE_API_KEY=key)
            services, _ = self.config()
            self.compose("up", "-d", "--no-deps", "--force-recreate", "content-service", timeout=150)
            self.containers(services, ("gateway", "content-service"), active=True)
            require(self.flags() == {"listening": listening, "youtube": youtube, "youtubeKeyPresent": bool(key)},
                    "Content did not apply the requested flags.")
            self.ready(listening=listening == "true" and youtube == "false")
        finally:
            self.env.update(original)

    def up(self, services):
        existing = self.containers(services)
        if "gateway" in existing and "content-service" in existing and all(
                existing[name]["State"]["Running"] for name in ("gateway", "content-service")):
            if self.flags() != {"listening": "true", "youtube": "false", "youtubeKeyPresent": False}:
                self.recreate()
        for service in self.apps:
            self.build(service)
        self.compose("up", "-d", "--no-deps", "--wait", "--wait-timeout", "120",
                     *self.databases, "rabbitmq", timeout=900)
        self.compose("up", "-d", "--no-deps",
                     *(app for app in self.apps if app != "chatbot-service"), timeout=300)
        if "chatbot-service" in self.apps:
            self.compose("up", "-d", "--no-deps", "--wait", "--wait-timeout", "120",
                         "chatbot-service", timeout=300)
            mode = services["chatbot-service"]["environment"]["CHATBOT_LLM_MODE"]
            print(f"Chatbot: {CHATBOT_MODES[mode]}.")
        self.containers(services, (*self.databases, "rabbitmq", *self.apps), active=True)
        require(self.flags() == {"listening": "true", "youtube": "false", "youtubeKeyPresent": False},
                "Content flags are unsafe.")
        self.ready(listening=True)
        self.media_space(0, 0)

    def refresh_chatbot(self, services):
        self.containers(services, ("gateway", "chatbot-db"), active=True)
        self.build("chatbot-service")
        self.compose("up", "-d", "--no-deps", "--wait", "--wait-timeout", "120",
                     "chatbot-service", timeout=300)
        self.containers(services, ("gateway", "chatbot-db", "chatbot-service"), active=True)
        summary = self.compose("exec", "-T", "chatbot-service", "uv", "run", "--no-sync",
                               "python", "scripts/ingest_knowledge.py", timeout=300)
        print(self.redact(summary), end="")

    def seed(self):
        self.ready()
        require(self.accounts.resolve() == self.accounts and self.accounts.is_file(), "Missing fixed accounts.json.")
        accounts = json.loads(self.accounts.read_text(encoding="utf-8"))
        for label, role in (("learner-a", "LEARNER"), ("learner-b", "LEARNER"),
                            ("teacher", "TEACHER"), ("admin", "ADMIN")):
            credential = {"email": f"e2e-{label}-{uuid4().hex}@example.test",
                          "password": secrets.token_hex(24)}
            self.secrets.append(credential["password"])
            session = auth("register", {**credential, "displayName": f"E2E {label}"})
            user = session["user"]
            require(user["role"] == "LEARNER", "Unexpected initial fixture role.")
            user_id = str(UUID(user["userId"]))
            if role != "LEARNER":
                granted = self.sql("identity-db", "WITH updated_user AS ("
                                   f"UPDATE identity_users SET role='{role}' WHERE user_id='{user_id}' RETURNING user_id), "
                                   "updated_role AS ("
                                   f"UPDATE identity_user_roles SET role_code='{role}' "
                                   "WHERE user_id IN (SELECT user_id FROM updated_user) AND role_code='LEARNER' "
                                   "RETURNING role_code) SELECT role_code FROM updated_role;")
                require(granted == role, "Role assignment failed.")
            session = auth("login", credential)
            require(session["user"]["role"] == role and session["accessToken"], "Fixture login role mismatch.")
            accounts.append({**credential, "userId": user_id, "role": role, "label": label})
            safe_write(self.accounts, json.dumps(accounts, indent=2) + "\n")
        print("Four accounts seeded; credentials are in the private accounts.json.")


def http(path, data=None):
    request = Request(GATEWAY + path, data=json.dumps(data).encode() if data else None,
                      headers={"Content-Type": "application/json"})
    try:
        with OPENER.open(request, timeout=4) as response:
            return response.status, response.read()
    except HTTPError as error:
        with error:
            return error.code, b""
    except (URLError, TimeoutError):
        return 0, b""


def auth(action, data):
    for delay in (6, 12, 24, 48, None):
        status, body = http(f"/ms/v1/identity/{action}", data)
        if status in (200, 201):
            return json.loads(body)
        if status != 429 or delay is None:
            raise Rejected(f"Identity {action} failed with HTTP {status}.")
        time.sleep(delay)


def arguments(argv):
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument("-Minimal", "--minimal", action="store_true")
    parser.add_argument("-YoutubeCheckpoint", "--youtube-checkpoint", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--target", default=GATEWAY)
    parser.add_argument("--since")
    parser.add_argument("action", choices=("init", "config", "build", "up", "stop", "start", "ps", "logs",
                                            "flyway", "probe-media", "media-space", "content-flags",
                                            "recreate-content", "refresh-chatbot", "seed", "seed-demo", "check-accounts",
                                            "smoke-sql", "smoke-internal", "smoke-logs", *QA_ACTIONS))
    parser.add_argument("parameters", nargs="*")
    parser.add_argument("-d", action="store_true")
    args = parser.parse_intermixed_args(argv)
    require(args.target == GATEWAY, "Expected the fixed E2E gateway URL.")
    require(not args.youtube_checkpoint or args.action == "recreate-content",
            "The YouTube checkpoint requires recreate-content.")
    parameters = args.parameters
    require(args.since is None or args.action == "logs", "Unexpected --since.")
    require(not args.dry_run or args.action != "config-check", "Use config for dry runs.")
    require(not args.d or args.action == "up", "Unexpected -d.")
    require(not args.minimal or args.action != "refresh-chatbot", "Chatbot requires the full E2E stack.")
    if args.action == "up":
        require(args.d and not parameters, "Expected up -d.")
    elif args.action in QA_SQL:
        require(len(parameters) == 1 and re.fullmatch(UUID_PATTERN, parameters[0]),
                "Expected one canonical attempt UUID.")
    elif args.action in ("svc-stop", "svc-start"):
        require(len(parameters) == 1 and parameters[0] in QA_SERVICES, "Unexpected fault target.")
    elif args.action == "logs" and args.since is not None:
        require(len(parameters) == 1 and parameters[0] in QA_SERVICES
                and re.fullmatch(QA_SINCE, args.since), "Expected ISO timestamp and an allowed service.")
        datetime.fromisoformat(args.since.replace("Z", "+00:00"))
    elif args.action in ("build", "logs", "flyway"):
        contexts = MINIMAL if args.minimal else FULL
        apps = {f"{name}-service" for name in contexts} | {"gateway"}
        databases = {f"{name}-db" for name in contexts}
        allowed = {"build": apps, "logs": apps | databases | {"rabbitmq"},
                   "flyway": {f"{name}-db" for name in contexts if name in FLYWAY_CONTEXTS}}
        require(len(parameters) == 1 and parameters[0] in allowed[args.action], "Unexpected service.")
    elif args.action == "recreate-content":
        require(parameters in ([], ["enable"], ["disable"], ["restore"]), "Unexpected Content operation.")
        require(not args.youtube_checkpoint or not parameters, "Unexpected checkpoint arguments.")
    elif args.action == "media-space":
        require(len(parameters) == 2 and all(re.fullmatch(r"[0-9]{1,20}", p) for p in parameters),
                "Expected reservation and next file in bytes.")
    elif args.action == "smoke-sql":
        require(len(parameters) == 2 and any(re.fullmatch(pattern, parameters[1])
                for pattern in SMOKE_SQL.get(parameters[0], ())), "Unexpected smoke SQL.")
    elif args.action == "smoke-internal":
        require(len(parameters) == 2 and parameters[0] in ("missing", "invalid", "fixture")
                and re.fullmatch(rf"/internal/lessons/{UUID_PATTERN}/"
                                 rf"(?:exercise-snapshot|access\?userId={UUID_PATTERN})", parameters[1]),
                "Unexpected internal smoke probe.")
    elif args.action == "smoke-logs":
        require(len(parameters) >= 2 and parameters[0] in ("assertions", "diagnostics")
                and set(parameters[1:]) <= {"gateway", "content-service", "identity-service",
                                            "interaction-service"}, "Unexpected smoke log request.")
    else:
        require(not parameters, "This operation takes no arguments.")
    return args


def run(args, stack):
    if args.action == "init":
        require(not args.dry_run, "Use config for dry runs.")
        stack.init()
        return
    stack.load()
    services, projection = stack.config()
    if args.dry_run:
        stack.containers(services)
        print(json.dumps(projection))
        return
    action = args.action
    parameters = args.parameters
    if action == "config-check":
        stack.containers(services)
        stack.compose("config", "--quiet")
        print("E2E config-check: PASS")
    elif action == "ps-running":
        found = stack.containers(services, ("gateway", "membership-service"), active=True)
        require("ALLOW_DEMO_PLAN_CHANGE=true" in found["membership-service"]["Config"]["Env"],
                "E2E Membership demo plan flag is missing.")
        print(stack.compose("ps", "--status", "running", "--services"), end="")
    elif action in QA_SQL:
        db, template = QA_SQL[action]
        stack.containers(services, ("gateway", db), active=True)
        sql = "BEGIN READ ONLY; " + template.format(attempt_id=parameters[0]) + "; ROLLBACK;"
        print(stack.compose("exec", "-T", db, "psql", "-X", "-A", "-t", "-w", "-q",
                            "-v", "ON_ERROR_STOP=1", "-U", "toeic",
                            "-d", db.replace("-", "_"), "-c", sql), end="")
    elif action in QA_MQ:
        stack.containers(services, ("gateway", "rabbitmq"), active=True)
        print(stack.compose("exec", "-T", "rabbitmq", "rabbitmqctl", "-q", *QA_MQ[action]), end="")
    elif action in ("svc-stop", "svc-start"):
        service = parameters[0]
        found = stack.containers(services, ("gateway", service))
        require(found["gateway"]["State"]["Running"], "Expected an active gateway.")
        if action == "svc-stop":
            stack.compose("stop", service, timeout=45)
        else:
            stack.compose("start", "--wait", "--wait-timeout", "60", service, timeout=65)
    elif action == "config":
        print(json.dumps(projection))
    elif action == "build":
        stack.build(parameters[0])
    elif action == "up":
        stack.up(services)
    elif action == "refresh-chatbot":
        stack.refresh_chatbot(services)
    elif action == "stop":
        stack.containers(services, ("gateway",))
        stack.compose("stop")
    elif action == "start":
        stack.containers(services, ("gateway",))
        require(stack.flags_when_stopped_safe(services), "Use up -d to restore safe Content flags.")
        stack.compose("start")
    elif action == "ps":
        print(stack.compose("ps", "-a"))
    elif action == "logs":
        service = parameters[0]
        if args.since is None:
            stack.logs(service)
        else:
            stack.containers(services, ("gateway", service), active=True)
            output = stack.redact(stack.compose("logs", "--no-color", "--since", args.since, service))
            # Drop lines with sensitive fields, including values outside the fixture's known secrets.
            for line in output.splitlines():
                if not re.search(r"authorization|bearer|cookie|password|token|secret|api[_-]?key|service[_-]?key",
                                 line, re.IGNORECASE):
                    print(line)
    elif action == "smoke-sql":
        db, sql = parameters
        stack.containers(services, ("gateway", db), active=True)
        print(stack.sql(db, sql + ";\n"))
    elif action == "smoke-internal":
        mode, route = parameters
        stack.containers(services, ("gateway", "content-service"), active=True)
        key = {"missing": "", "invalid": "smoke-invalid-key", "fixture": stack.env["INTERNAL_SERVICE_KEY"]}[mode]
        output = stack.compose("exec", "-T", "gateway", "sh", "-c", SMOKE_INTERNAL, "sh",
                               "http://content-service:8085/ms/v1/contents/listening" + route, stdin=key + "\n")
        print(output, end="")
    elif action == "smoke-logs":
        mode, *targets = parameters
        containers = stack.containers(services, ("gateway", *targets), active=mode == "assertions")
        sys.stdout.reconfigure(encoding="utf-8")
        if mode == "assertions":
            require(stat.S_ISFIFO(os.fstat(sys.stdout.fileno()).st_mode),
                    "Smoke assertions must capture logs in memory.")
            print(stack.compose("logs", "--no-color", *targets), end="")
        else:
            if "content-service" in containers:
                stack.secrets.extend(value.split("=", 1)[1]
                                     for value in containers["content-service"]["Config"]["Env"]
                                     if value.startswith("YOUTUBE_API_KEY="))
            print(stack.redact(stack.compose("logs", "--no-color", "--tail=300", *targets)), end="")
    elif action == "recreate-content":
        if args.youtube_checkpoint:
            key = os.environ.get("YOUTUBE_API_KEY", "")
            require(os.environ.get("LISTENING_YOUTUBE_ENABLED") == "true" and key,
                    "Set the checkpoint flag and key in the runner environment.")
            stack.secrets.append(key)
            try:
                stack.recreate(youtube="true", key=key)
                print("YouTube checkpoint active. Press Enter to restore smoke settings.", flush=True)
                input()
            finally:
                stack.recreate()
        else:
            stack.recreate(listening="false" if parameters == ["disable"] else "true")
    else:
        target = parameters[0] if action == "flyway" else "content-service"
        if action in ("seed", "check-accounts"):
            stack.containers(services, ("gateway", *stack.databases, *stack.apps), active=True)
        else:
            stack.containers(services, ("gateway", target), active=True)
        if action == "flyway":
            print(stack.sql(target, "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;"))
        elif action == "content-flags":
            print(json.dumps(stack.flags()))
        elif action == "probe-media":
            print(stack.compose("exec", "-T", "content-service", "sh", "-ec",
                                'dir=/var/toeic/listening; test "$(id -u)" = 10001; ls -ldn "$dir"; '
                                'probe=$(mktemp "$dir/.smoke-XXXXXX"); rm -- "$probe"'), end="")
        elif action == "media-space":
            stack.media_space(*map(int, parameters))
        else:
            require(stack.flags() == {"listening": "true", "youtube": "false", "youtubeKeyPresent": False},
                    "Content flags are unsafe; restore them through the wrapper.")
            if action == "seed":
                stack.seed()
            else:
                require(stack.accounts.resolve() == stack.accounts, "Unexpected accounts.json path.")
                accounts = json.loads(stack.accounts.read_text(encoding="utf-8"))
                require(accounts and len({account["email"] for account in accounts}) == len(accounts),
                        "Fixture accounts are missing or duplicated.")
                for account in accounts:
                    session = auth("login", {key: account[key] for key in ("email", "password")})
                    require(session["user"]["userId"] == account["userId"] and session["accessToken"],
                            "Fixture login identity mismatch.")
                    if session["user"]["role"] != account["role"]:
                        from seed_demo import Api
                        access = Api().get("/ms/v1/identity/rbac/me", session["accessToken"])
                        require(account["role"] in access["roles"], "Fixture login role mismatch.")
                print(f"Verified {len(accounts)} fixture logins.")


def main(argv):
    try:
        # Parse and reject unknown flags before creating files or reaching Docker.
        args = arguments(argv)
        if args.action == "seed-demo":
            require(not args.minimal, "Demo seed requires the full E2E stack.")
            from seed_demo import run as seed_demo
            seed_demo(dry_run=args.dry_run)
            return 0
        directory = private_directory()
        with locked(directory):
            run(args, Stack(directory, args.minimal))
        return 0
    except Rejected as error:
        print(f"E2E: {error}", file=sys.stderr)
    except (OSError, ValueError, KeyError, EOFError, subprocess.SubprocessError, KeyboardInterrupt) as error:
        print(f"E2E failed ({type(error).__name__}).", file=sys.stderr)
    return 1


if __name__ == "__main__":
    # seed_demo imports the wrapper's helpers and must share its exception class.
    sys.modules.setdefault("compose", sys.modules[__name__])
    sys.exit(main(sys.argv[1:]))
