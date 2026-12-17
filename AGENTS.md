
# TOEIC Microservices — Agent Guidelines

## Stack

Java 21 · Spring Boot 4.1.1 · Python 3.14 (FastAPI, uv, SQLAlchemy 2 async, Alembic, pgvector, langchain-core + langchain-google-genai) · PostgreSQL 17 · RabbitMQ 3.13 · Nginx 1.27 · Flyway / Alembic migrations · JUnit 5 + Mockito / pytest · Docker Compose (gateway, RabbitMQ, 6 Java services + 1 Python `chatbot-service`, 7 PostgreSQL databases — 16 containers total).

Frontend:

- **Primary:** `frontend/` — React 18, TypeScript 5, Vite, Tailwind CSS (see `frontend/package.json`).
- **Legacy:** `web/` — Vanilla JS (no framework), still maintained.

## Architecture

- Seven bounded contexts: **Identity** (IAM), **Content** (quiz catalog), **Assessment** (exam execution + DDD aggregate), **Interaction** (reviews + activity), **Membership** (plan entitlement), **Vocabulary** (vocabulary study), **Chatbot** (read-only TOEIC assistant + hybrid RAG tips in Python).
- Database per Service: seven PostgreSQL databases, one per service (`chatbot-db` uses `pgvector/pgvector:pg17`); cross-service references are bare UUIDs only.
- Layering per service: `entrypoints/core/data/adapters` — reference: `assessment-service/` (Java) and `chatbot-service/app/` (Python `Protocol` ports; `core` imports no FastAPI/SQLAlchemy/LangChain/HTTPX).
- Assessment is the most fully layered service (Aggregate, Application Service, Ports). Content and Membership have business logic in Controllers (known gap, see audit).
- Gateway (Nginx) is the only public entrypoint; internal routes are blocked at gateway level.
- Transactional Outbox: Assessment grades and publishes `AttemptGraded` → RabbitMQ → Interaction.

## Branching (user-confirmed)

- `develop` is the default development branch; `main` is the integration/release branch.
- Do not create or switch branches unless explicitly requested.
- This supersedes any older text in `.agents/` (e.g. `toeic-workspace-rules.md`) that names `main` as the development branch. All other safety rules there remain in force.

## Instruction Sources

Claude Code and Antigravity must read the same sources. `AGENTS.md` is the entry point; `.agents/` holds the detail.

1. `.agents/rules/toeic-workspace-rules.md` — read for **every** task.
2. `.agents/rules/backend.md` and/or `.agents/rules/frontend.md` — read according to scope.
3. `.agents/skills/<skill-name>/SKILL.md` — read per the Skill Routing table below.
4. `.agents/workflows/<name>.md` — read the workflow matching the task (feature-development, frontend-change, debugging, code-review, architecture-review, verification-gate).

Notes:

- Skills here are **instruction files**, not necessarily tools registered in the agent. Where a skill is not registered in the tool, open and follow its `SKILL.md` manually. Do not assume Claude Code has a `toeic-*` skill registered or that a `Skill` call will work.
- Workflows are step documents, not slash commands. Do not assume an Antigravity workflow or slash command runs automatically in Claude Code; read the file and follow its steps.
- Precedence: user's explicit instruction > this file > `.agents/`. Where `.agents/` contains outdated architecture or branch information, this file wins (its facts were checked against source, `docker-compose.yml` and `frontend/package.json`). Existing safety rules are never weakened by this precedence.
- Edit instructions only in `AGENTS.md` or `.agents/`; do not keep per-tool copies.

## Working Rules

- Preserve existing user changes; never reset, clean, or run destructive Git commands.
- Never use `git add .`; stage only specific, scoped files. Never automatically commit, push, or merge; do so only when the user explicitly allows it.
- Make small, scoped, independently verifiable changes (prefer one service per task).
- Read only files relevant to the current task; avoid unnecessary audits and context loading.
- Run relevant tests before proposing commits for user approval.
- Never change business behavior during package refactoring.
- Do not modify database migrations without explicit instruction.
- Never run `docker compose down -v` or delete volumes.
- Do not expose secrets in logs, diffs, or reports.
- Avoid repeating tests already verified unless affected by changes.
- Preserve approved business, architecture, security, and Design System rules.

## Two-Agent Coordination (Claude Code + Antigravity)

- Both agents use the same instruction sources listed above.
- Never edit the same file, or an unassigned shared scope, at the same time.
- Every task must state: responsible agent, scope, baseline SHA, acceptance criteria, and quality gates.
- Cross-review must compare the actual source code and `git diff`; do not trust the other agent's report by default.
- Label every claim by evidence level:
  - **source-verified** — confirmed by reading code/config/diff.
  - **test-verified** — confirmed by a test run (record command, result, SHA).
  - **runtime-verified** — confirmed against the running system.
- Commit, push, and merge only with explicit user permission.

## Skill Routing

Always load `toeic-planning` first to scope the task, and `toeic-verification` last before declaring done. "Load" means read the file at `.agents/skills/<name>/SKILL.md`.

| Task | Skills to load |
| --- | --- |
| Any task (start) | `toeic-planning` |
| UI / frontend change | `toeic-mvp-guardian` + `toeic-ui-ux` |
| Backend feature | `toeic-mvp-guardian` + `toeic-backend-standards` + `toeic-domain-business` |
| Business / domain change | `toeic-mvp-guardian` + `toeic-domain-business` + `toeic-architecture-qa` |
| API / contract change | `toeic-mvp-guardian` + `toeic-api-contract` + `toeic-architecture-qa` |
| Security change | `toeic-mvp-guardian` + `toeic-security-checklist` |
| Cross-service change | `toeic-mvp-guardian` + `toeic-domain-business` + `toeic-architecture-qa` |
| Debugging | `toeic-debugging-guide` + `toeic-mvp-guardian` |
| Code review / PR audit | `code-review` / `toeic-code-review` |
| Testing / Regression check | `testing-workflow` + `toeic-test-strategy` |
| Full MVP review / audit | `toeic-mvp-guardian` + `toeic-ui-ux` + `toeic-domain-business` + `toeic-architecture-qa` |
| Any task (end) | `toeic-verification` / `testing-workflow` |

Load the applicable set for the task; for tasks spanning categories, use their combined set.

## Validation

- Run focused tests first; full regression only when cross-service changes are involved.
- Keep tool outputs short; inspect errors rather than printing full logs.
- Report only: changed files, tests, failures, remaining risks.
- Preserve evidence for architecture quality scenarios (SHA, timestamp, command, result).
- Legacy frontend (`web/`): `node --check web/app.js` before closing task.
- New React frontend (`frontend/`): `npm run lint`, `npm run typecheck`, `npm run build`, and relevant tests before closing task.
- Python Chatbot service (`chatbot-service/`): `uv run ruff check .`, `uv run ruff format --check .`, `uv run mypy --strict app`, `uv run pytest tests/unit`, and `uv run pytest tests/integration` (unit/integration tests must use fake LLM/embeddings and never send real requests to Gemini).
