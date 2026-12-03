"""Check the Compose model from stdin without printing environment values."""

import argparse
import json
import re
import sys
from pathlib import Path


COMPOSE_VAR = re.compile(r"(?<!\$)\$\{([A-Z][A-Z0-9_]*)\b")
SPRING_VAR = re.compile(r"\$\{([A-Z][A-Z0-9_]*)(?=[:}])")
EXAMPLE_VAR = re.compile(r"^\s*(?:#\s*)?([A-Z][A-Z0-9_]*)=", re.MULTILINE)

# These Content tunables use Spring defaults in Compose. Native runs may override them.
NATIVE_ONLY = {
    "content-service": {
        "LISTENING_LEARNER_MAX_VIDEOS",
        "LISTENING_LEARNER_MAX_FILE_BYTES",
        "LISTENING_LEARNER_MAX_TOTAL_BYTES",
        "LISTENING_TEACHER_MAX_VIDEOS",
        "LISTENING_TEACHER_MAX_FILE_BYTES",
        "LISTENING_TEACHER_MAX_TOTAL_BYTES",
        "LISTENING_RESERVATION_TTL_SECONDS",
        "LISTENING_PLAYBACK_TTL_SECONDS",
        "LISTENING_UPLOAD_HEARTBEAT_SECONDS",
        "LISTENING_UPLOAD_STALE_SECONDS",
        "LISTENING_PURGE_MAX_ATTEMPTS",
        "LISTENING_PURGE_BACKLOG_BLOCK",
        "LISTENING_SWEEPER_INTERVAL_SECONDS",
        "LISTENING_MAX_PRIVATE_LESSONS",
        "LISTENING_MAX_CATALOG_LESSONS_PER_OWNER",
        "LISTENING_CATALOG_PAGE_SIZE",
    },
}


def wiring_errors(model, example, spring_variables, compose_source):
    errors = [
        f".env.example: {name} has no Compose interpolation"
        for name in sorted(example - set(COMPOSE_VAR.findall(compose_source)))
    ]
    for service, variables in sorted(spring_variables.items()):
        environment = model["services"].get(service, {}).get("environment", {})
        for name in sorted(variables):
            if name in example:
                if name not in COMPOSE_VAR.findall(environment.get(name) or ""):
                    errors.append(f"{service}: {name} is not passed through from .env.example")
            elif name not in NATIVE_ONLY.get(service, ()) and not environment.get(name):
                errors.append(f"{service}: {name} has no environment wiring")
    return errors


def youtube_errors(model):
    environment = model["services"].get("content-service", {}).get("environment", {})
    if environment.get("LISTENING_YOUTUBE_ENABLED") != "false" or environment.get("YOUTUBE_API_KEY") != "":
        return ["content-service: YouTube must be explicitly disabled with an empty key"]
    return []


def import_defaults_errors(model):
    environment = model["services"].get("content-service", {}).get("environment", {})
    errors = []
    if environment.get("IMPORT_EXAM_ENABLED") not in ("false", "${IMPORT_EXAM_ENABLED:-false}"):
        errors.append("content-service: IMPORT_EXAM_ENABLED must default to false")
    if environment.get("IMPORT_ALLOW_SYNTHETIC_SOURCES") not in ("false", "${IMPORT_ALLOW_SYNTHETIC_SOURCES:-false}"):
        errors.append("content-service: IMPORT_ALLOW_SYNTHETIC_SOURCES must default to false")
    if environment.get("IMPORT_SYNTHETIC_REGISTRY_PATH") not in ("", "${IMPORT_SYNTHETIC_REGISTRY_PATH:-}"):
        errors.append("content-service: IMPORT_SYNTHETIC_REGISTRY_PATH must default to empty")
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--youtube-disabled", action="store_true")
    args = parser.parse_args()
    model = json.load(sys.stdin)
    if args.youtube_disabled:
        errors = youtube_errors(model)
    else:
        root = Path(__file__).resolve().parents[2]
        example = set(EXAMPLE_VAR.findall((root / ".env.example").read_text(encoding="utf-8")))
        spring_variables = {
            path.relative_to(root).parts[0]: set(SPRING_VAR.findall(path.read_text(encoding="utf-8")))
            for path in root.glob("*-service/src/main/resources/application.properties")
        }
        errors = wiring_errors(model, example, spring_variables, (root / "docker-compose.yml").read_text(encoding="utf-8"))
        errors.extend(import_defaults_errors(model))
    for error in errors:
        print(error, file=sys.stderr)
    return bool(errors)


if __name__ == "__main__":
    sys.exit(main())
