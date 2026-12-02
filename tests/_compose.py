"""Compose and HTTP target selection for the four Python regression scripts."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.request import HTTPRedirectHandler, ProxyHandler, build_opener, urlopen

ROOT = Path(__file__).resolve().parents[1]
LOCAL_URL = "http://127.0.0.1:18088"
WRAPPER = ROOT / "scripts/e2e/compose.py"
SCRIPTS = {
    "smoke.py": (
        "register + JWT", "public quiz list does not reveal answer key",
        "learner RBAC denies teacher authoring", "internal answer-key route blocked by Gateway",
        "FREE user denied premium quiz",
        "attempt submission idempotent; correctChoice and explanations returned only after grading",
        "ownership guard", "demo PRO entitlement unlocks premium quiz",
        "interaction review", "RabbitMQ outbox -> Interaction activity delivered",
    ),
    "test_quota_concurrency.py": ("9 attempts created", "Exactly 10 attempts persisted"),
    "test_concurrent_submit.py": ("QA-02",),
    "test_fault_injection.py": ("A", "B"),
}


def local():
    return os.getenv("TOEIC_E2E") == "1"


def gateway_url():
    if not local():
        return os.getenv("GATEWAY_URL", "http://localhost:8088").rstrip("/")
    if os.getenv("GATEWAY_URL", LOCAL_URL) != LOCAL_URL:
        raise SystemExit("Expected the isolated E2E gateway at " + LOCAL_URL)
    if os.getenv("COMPOSE_PROJECT_NAME", "toeic-e2e") != "toeic-e2e":
        raise SystemExit("Expected the toeic-e2e Compose project")
    return LOCAL_URL


def compose(*legacy_args, e2e, timeout=20):
    if local():
        gateway_url()
        command = [sys.executable, str(WRAPPER), *e2e]
    else:
        command = ["docker", "compose", *legacy_args]
    result = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, timeout=timeout)
    if result.returncode:
        detail = "" if local() else ": " + result.stderr.strip()
        raise RuntimeError(f"Compose operation exited {result.returncode}{detail}")
    return result.stdout


class RejectRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


LOCAL_OPENER = build_opener(ProxyHandler({}), RejectRedirect())


def open_gateway(request, timeout):
    if not local():
        return urlopen(request, timeout=timeout)
    if not request.full_url.startswith(gateway_url() + "/"):
        raise ValueError("Request is outside the isolated E2E gateway")
    return LOCAL_OPENER.open(request, timeout=timeout)


def preflight():
    if local():
        compose(e2e=("ps-running",))


def case_results(script, output, returncode):
    """Return only fixed case labels and statuses, never the subprocess output."""
    lines = re.sub(r"(?m)^\d{4}-\d\d-\d\dT\S+ ", "", output).splitlines()
    cases = dict.fromkeys(SCRIPTS[script], "NOT_RUN")
    for case in cases:
        marker = f"{case} PASS:" if script.startswith(("test_concurrent", "test_fault")) else f"PASS: {case}"
        if any(line == marker if marker.startswith("PASS: ") else line.startswith(marker) for line in lines):
            cases[case] = "PASS"
        if any(line.startswith(f"{case} FAIL:") for line in lines):
            cases[case] = "FAIL"
    if any(re.search(r"\bSKIP(?:PED)?\b", line) for line in lines):
        if script == "smoke.py" and "SKIP: self-enroll disabled; premium remains protected" in lines:
            cases["demo PRO entitlement unlocks premium quiz"] = "SKIPPED"
        else:
            cases["unidentified case"] = "SKIPPED"
    if returncode:
        cases["script exit"] = "FAIL"
    return cases


def run_regressions():
    if not local():
        raise SystemExit("Set TOEIC_E2E=1 to run regressions on the isolated fixture")
    try:
        preflight()
    except (OSError, RuntimeError, subprocess.TimeoutExpired):
        print("Regression preflight: NOT_RUN")
        return 1
    passed = True
    for index, script in enumerate(SCRIPTS):
        if index:
            time.sleep(65)
        try:
            result = subprocess.run(
                [sys.executable, str(ROOT / "tests" / script)], cwd=ROOT,
                capture_output=True, text=True, errors="replace", timeout=600,
            )
            cases = case_results(script, result.stdout + "\n" + result.stderr, result.returncode)
        except (OSError, subprocess.TimeoutExpired):
            cases = dict.fromkeys(SCRIPTS[script], "NOT_RUN")
        print(json.dumps({"script": script, "cases": cases}), flush=True)
        passed &= all(status == "PASS" for status in cases.values())
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(run_regressions())
