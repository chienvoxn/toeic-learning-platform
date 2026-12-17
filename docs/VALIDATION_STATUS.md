# Validation status — TOEIC Microservices MVP

## DEF-F5 verification at 741ef5d

The checkout at `741ef5d7e7ae86b999eaaf80be868567e8c80f9e` was rebuilt on 17/12/2026 ICT in the existing `toeic-e2e` project on port 18088. The loopback gateway and seed data were used for QA-01, QA-02 and QA-04.

| Evidence level | Scope | Result |
|---|---|---|
| runtime-verified | Rebuild and seed | 16/16 containers running. Flyway successful in six Java databases. Both seed runs exited 0 with the same counts for Listening lessons and quiz parts with required media. [Rebuild log](evidence/rebuild-741ef5d.txt) |
| runtime-verified | QA-01 | PASS. Valid Learner JWT received 403 on quiz creation. SQL quiz count 56 to 56 and fixture-title count 0 to 0. Teacher/Admin creation, attempt ownership and FREE/PRO observations passed. |
| runtime-verified | QA-02 | PASS. 10/10 HTTP 200 with identical `GRADED` results. One persisted grade and one `AttemptGraded` outbox row in SQL. |
| test-verified | QA-03 | PASS in CI. 2/2 outage cases with persisted grades and matching delivery within 60 s of restoration (A 11.273 s and B 5.124 s). [CI fault injection log](evidence/qa03-fault-injection-ci-741ef5d.txt) |
| runtime-verified | QA-04 | PASS. 50 VUs over 60 s. p95 72.80 ms, 0/5,755 HTTP failures, 17,265/17,265 validation checks passed. |

Browser UI verification is **NOT_RUN**. The Browser panel remained signed out of the demo accounts at the time of capture. See the [UI verification matrix](SUBMISSION_EVIDENCE.md#def-f5-browser-ui).

[Capture manifest and image IDs](evidence/741ef5d.md)

## DEF-A verification at 6d3a216

Baseline `6d3a2163f2911ffe6b809ab160f8ecff5d857413` on `develop-micro`, audited 17/12/2026 ICT. Results below are transcribed from **DEF-A · Đối chiếu kiến trúc và hồ sơ bảo vệ TOEIC**, sections 1–2 and the filtered log appendix. The architecture is traced to Compose and Gateway in the [architecture document](EXAM_ARCHITECTURE.md).

| Evidence level | Scope | Result |
|---|---|---|
| source-verified | [Compose](../docker-compose.yml), Gateway and packages at baseline | 7 apps, 7 DB, 16 containers in Base Compose. |
| test-verified | [GitHub Actions run 50007994550](https://github.com/chienvoxn/toeic-learning-platform/actions/runs/50007994550), started 15:14:01 ICT | **21/22 jobs passed**, overall failure. Compose & JavaScript failed at the E2E wrapper safety/regression step. |
| test-verified | Local `python -m unittest discover -s scripts/e2e -v` at baseline | **32/33 passed**. `test_checkout_dotenv_canary_is_ignored_by_config_check` failed with `Unexpected service list` because Full inventories six app/DB pairs and Compose adds Chatbot. |
| test-verified | Local `node --check web/app.js` at baseline | Exit 0. |
| runtime-verified | Live target via loopback 18088 | 14 containers observed with no Chatbot pair. `/`, `/play/` and quiz list returned 200. Identity profile, Vocabulary decks and Game profile returned 401 to unauthenticated GETs. Gateway blocked the Listening internal probe and Chatbot health with 404. Image revision/digest and write-path smoke are pending. |

### Test totals in baseline CI

| Job or suite | DEF-A result |
|---|---|
| Java matrix, `mvn -B clean verify` | 6/6 jobs. Identity 14 passed. Content 482 passed and 59 skipped. Assessment 31 passed. Interaction 11 passed. Membership 1 passed. Vocabulary 50 passed and 9 skipped. **657 recorded, 589 passed, 68 skipped, 0 failures/errors**. |
| Isolated PostgreSQL jobs | Content DB 86 passed, Content Listening 229, Interaction Listening 71, Vocabulary DB 78. Flyway/RBAC/media checks for Identity, Assessment and Membership passed 8, 9 and 3 respectively. |
| F02 | 4 RabbitPublisher, 1 OutboxRetry, 2 InteractionPostgres, 1 GameRabbit, plus a separately executed routed ACK case. |
| React | Lint, typecheck and build passed. Vitest reported 59 passing test files. |
| Expo | Lint and typecheck passed. Jest reported 12 suites and 93 passing tests. |
| Chatbot | Ruff lint/format and strict mypy passed. Pytest reported 30 passing unit/integration cases. |
| Python full-stack | 4 scripts passed with the no-SKIP gate: smoke, quota contention, concurrent submit and fault injection. |

The Java matrix and isolated jobs overlap, so their counts are reported per suite. The Vocabulary DB contract job used an Interaction JAR pinned at `4bf5331`. F02 and Interaction coverage also exercised the checkout at `6d3a216`.

- QA-02 and QA-03 have test-verified CI coverage. Archive matching HTTP/SQL and recovery evidence with the selected defense revision.
- QA-01 needs a valid Learner JWT 403 with before/after SQL counts at the selected revision. QA-04 needs a fresh isolated k6 run. Preserve the conditions of the [historical results](#recorded-baseline-and-historical-qa-runs).
- K08 · **chờ Owner** for the official boilerplate and conformance confirmation. K01 · **chờ Owner** for the official topic approval. Confirm Chatbot inclusion after rehearsing it on the target.

## Historical exam upgrade verification — 24/11/2026 ICT

The submission baseline is `0112dc7`. The tests below ran against the Admin/Profile source in the working tree on `feature/exam-eve-upgrade` before packaging. The evidence records the run time and environment separately from historical baseline results.

| Local suite | PASS | FAIL | SKIPPED | Evidence |
|---|---:|---:|---:|---|
| Frontend regression | 48 | 0 | 0 | [TAP](evidence/exam-upgrade-20261124-122302-frontend.txt) |
| Content Maven with isolated PostgreSQL 17 | 5 | 0 | 0 | [Maven](evidence/exam-upgrade-20261124-122302-content-maven.txt) |
| Gateway Admin API and Edge, including session restore | 16 | 0 | 0 | [Live Admin](evidence/exam-upgrade-20261124-122302-live-admin-edge.txt) |
| Additional Profile, RBAC and Teacher ownership | 5 | 0 | 0 | [RBAC and Profile](evidence/exam-upgrade-20261124-122302-rbac-profile.txt) |
| End-to-end smoke | 10 | 0 | 0 | [Smoke](evidence/exam-upgrade-20261124-122302-smoke.txt) |
| Compose and HTTP preflight | 12/12 services running | 0 | 0 | [Compose and three HTTP 200 probes](evidence/exam-upgrade-20261124-122302-compose-gateway.txt) |

The two static checks were `node --check web/app.js` and `git diff --check`. Prior Maven and smoke attempts hit HTTP timeouts. The table records the successful final runs. The workflow runs ordinary Maven verification and static checks. The isolated PostgreSQL fixture, browser tests and smoke are local evidence. [Historical Actions for the upgrade branch](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions?query=branch%3Afeature%2Fexam-eve-upgrade).

## Historical baseline CI and live verification (24/11/2026)

[CI run #7](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions/runs/45244105920) on `2e2681e` finished successfully with **6/6 jobs**. These CI jobs validate build, tests, JavaScript and Compose configuration; they **do not** run F-02 or QA-03.

| Scope | Latest result | Source and limitation |
|---|---|---|
| F-02 PostgreSQL real transaction race | **PASS 1/1** | Local Maven/PostgreSQL 17 fixture on checkout `ff9955b`; one transaction inserts, competing transaction no-ops. Raw Maven log not yet archived. |
| F-02 RabbitMQ mandatory ACK/return/NACK/retry | **PASS 4/4** (ACK-only additionally **1/1**) | Local Maven/RabbitMQ 3.13 fixture on `ff9955b`; confirms, routing returns, NACK and withheld confirm/connection reset. Full log not yet archived. |
| F-02 combined outbox retry → idempotent activity | **PASS 2/2** | Two Maven JVM runs on `ff9955b`; broker ACK then simulated SQL mark-published commit failure, duplicate delivery and exactly one projected activity by event ID. Raw log not yet archived. |
| QA-03 A: Interaction outage | **PASS** | [24/11 evidence](evidence/qa03-fault-injection-20261124-011437.txt), HEAD recorded as `ff9955b`; grading HTTP 200, grade persisted, activity recovered via SQL and API; 29.36 s submit-to-activity. |
| QA-03 B: RabbitMQ outage | **PASS** | Same log; grading HTTP 200 while broker down, outbox pending, activity recovered; 32.14 s submit-to-activity. Retry warning count was 0 in sampled log; not evidence of retry count. |
| QA-03 restoration | **PASS** | 12/12 services restored; distinct A/B event IDs, exit code 0. |
| Historical code CI | **PASS 6/6** | [GitHub Actions run #7](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions/runs/45244105920). |

Historical checkpoints retain the recorded revision, conditions and evidence. Instructor boilerplate comparison remains open. [Audit](FINAL_AUDIT_KTPM_KTHDV.md).

---

## Historical Phase 1–3B source checkpoint

**PARTIAL / NOT READY for demo deployment.** This checkpoint covers the local Phase 1–3B changes above `e9022b1`, including Assessment question order preservation.

- Frontend regression passed 46/46. Focused Assessment unit and loopback HTTP tests passed 16/16. Assessment V4 also passed a SQL smoke with synthetic legacy rows on isolated PostgreSQL 18.
- Content V3 passed 3/3 in the earlier isolated PostgreSQL 18 run. The subsequently added transaction rollback and publish response-loss tests are pending execution.
- Content V3 and Assessment V4 are pending migration on the demo. The PostgreSQL 17 migration and rollback drill, the live Content → Assessment flow and F-02 integration remain **NOT VERIFIED** for this checkpoint.

## Historical verification at 730dd5c and submission checks

| Scope | Result and evidence |
|---|---|
| GitHub revision (K07) | **PASS.** GitHub resolves the full SHA. The workflow run and all six job records report the matching SHA. [revision 730dd5c](https://github.com/chienvoxn/toeic-learning-platform-microservices/commit/730dd5cca4a9f8690720b4379bda8458e64707e0) · [CI run 45022782408](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions/runs/45022782408) |
| GitHub CI | **PASS, 6/6 jobs.** Run 45022782408 was triggered by push on the submission branch and finished 2026-11-22 19:32:34 ICT (12:32:34 UTC). Five Java 21 Maven clean verify jobs passed (Identity, Content, Assessment, Interaction, Membership). The sixth passed JavaScript syntax and Compose config checks. Its scope is static validation and Java build/test. [Job list](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions/runs/45022782408/jobs) · [Workflow](../.github/workflows/microservices-ci.yml) |
| Compose filename (K15) | **PASS, configuration only.** Renamed the single root file to [docker-compose.yml](../docker-compose.yml) with identical bytes. Explicit old/new name and new default discovery returned identical resolved JSON with the same example environment. Default local `docker compose config --quiet` also passed. Project name and 12 services were preserved. |
| Local runtime and regression | **PARTIAL.** Clean image build, full-stack readiness and new smoke/quota/concurrent-submit evidence are pending at `730dd5c`. The current local Compose check observed only Gateway running and HTTP 502 for the catalog. Historical runtime and QA evidence is listed below. |
| Official boilerplate (K08) | **PARTIAL.** All five services have the documented layers. The instructor's official boilerplate remains to be obtained and compared. [Audit matrix](FINAL_AUDIT_KTPM_KTHDV.md#22-ktpm) |
| Submission figures | [Timestamped QA-01–04 and report figures](SUBMISSION_EVIDENCE.md). The chart derives from archived k6 JSON. PNG diagrams derive from Mermaid design documents. Live demo captures are pending. |

Submission documentation checks passed for 219 relative paths and heading fragments across 11 Markdown files. Mermaid 11.17.2 parsed and rendered all 14 blocks in Chromium. PowerShell parsed the demo script and five README examples. `git diff --check` passed including new files, and detect-secrets reported zero findings across the seven changed text files. The 12 PNGs decoded successfully and were visually reviewed.

## Historical verification at 41b192d

| Stage | Result and evidence |
|---|---|
| Maven clean verify | **PASS, five services.** Identity 3, Content 0, Assessment 12, Membership 1, Interaction 1. Total 17 tests, zero failures, errors or skips. Content has no unit tests. Maven ran in fresh copies of the module sources with the local dependency cache. [Environment and raw Maven output](evidence/e04-e05-41b192d-build.txt) |
| Compose config and no-cache build | **PASS.** Config exited 0 and the full project no-cache build completed in 210.81 s. Compose reported exit 0 for `up -d --no-build --wait`. The run used `toeic-microservices-mvp` with the existing DB and broker volumes. [Compose output](evidence/e04-e05-41b192d-runtime.txt) |
| Application startup verification | **PASS after targeted recovery.** Docker Engine 29.8.2 responded. The continuation initially found 11/12 containers running. Interaction had exited after a Flyway connection timeout. Its database was healthy and the host reported 504,420 KiB free at recovery. Starting only the existing Interaction container yielded five Spring Boot `Started` markers, 12 running containers, zero one-offs and HTTP 200 at the Gateway quiz endpoint. The initial deployment required this manual recovery. [Runtime output and diagnostics](evidence/e04-e05-41b192d-runtime.txt) |
| Smoke | **PASS, 10/10 checks, exit 0.** Coverage included demo PRO, ownership and delivery of an activity through Outbox and RabbitMQ. [Raw output](evidence/e04-e05-41b192d-tests.txt) |
| Daily quota concurrency | **PASS, exit 0.** After nine sequential starts, the ten concurrent starts returned one HTTP 200 and nine HTTP 429 responses. Ten attempts were persisted in total. [Raw output](evidence/e04-e05-41b192d-tests.txt) |
| Concurrent submit | **NOT RUN in the continuation.** Available RAM dropped to 51,780 KiB before this script, so the runner stopped. The archived QA-02 result below retains its original provenance. [Preflight and exit record](evidence/e04-e05-41b192d-tests.txt) |
| GitHub CI | **Not verified at this SHA.** GitHub returned 422 for the commit lookup and the combined status list was empty. Local Maven and Docker results have their own evidence above. |

## Recorded baseline and historical QA runs

| Validation | Result and evidence |
|---|---|
| Assessment unit tests | **12 passed in local Surefire reports** under `assessment-service/target/surefire-reports/`. `AttemptDomainTest` 5 and `AttemptApplicationServiceTest` 7, zero failures, errors and skips. Reviewed existing reports. They are build outputs without commit metadata and were not regenerated during the documentation review. |
| Functional E2E smoke | **10 checks passed in the prior run as reported by the project owner.** The run above provides independent evidence at `41b192d`, with demo PRO coverage in that environment. [Smoke script](../tests/smoke.py) |
| Daily quota concurrency | **Passed in the prior run as reported by the project owner.** The run above provides independent evidence at `41b192d` for the start and quota reservation scenario. [Quota test](../tests/test_quota_concurrency.py) |
| Static baseline checks | Previous restricted-environment review recorded successful XML parsing of five POMs, PyYAML parsing of Compose, `node --check web/app.js` and smoke script syntax. The earlier `javac -proc:none` inspection lacked dependencies and cannot serve as full build evidence. |
| Docker Compose config | **Historical static check passed.** `docker compose config --quiet` exited 0. This checks resolved configuration. Runtime inspection via `docker compose ps` was denied by the sandbox at the Docker socket. |
| Security and RBAC (QA-01) | **Passed on the existing Compose stack at checkout `aa43453`, 2026-11-22.** Learner authoring returned 403, total quizzes stayed 2 → 2 and the run-specific title stayed 0 → 0. Teacher and Admin authoring each returned 200 and added one quiz. Admin granted Teacher with SQL count 0 → 1. Learner and Teacher grant attempts returned 403 with counts 0 → 0. The attempt owner received 200 and non-owner Learner/Admin received 404. FREE premium start returned 403 with count 0 → 0. Demo PRO returned 200 with count 0 → 1. The synthetic Admin login was disabled and verified with 401. [Timestamped HTTP and SQL log](evidence/qa01-security-rbac-aa43453.txt) |
| Concurrent submit (QA-02) | **Passed on the Windows Compose stack, 2026-11-22.** 10/10 HTTP 200 with the same grade and exactly one outbox event. The archived log records neither a checkout nor an image SHA. [QA-02 log](evidence/qa02-concurrent-submit.txt) |
| Fault injection (QA-03 A) | **Passed on the Windows Compose stack, 2026-11-22.** During the Interaction outage, submit returned HTTP 200, Assessment persisted the grade, and the queue held a ready message with no consumers. After restart the same outbox event ID appeared in `learning_activities` and the authenticated API. [QA-03 log](evidence/qa03-fault-injection-20261122-134619.txt) |
| Fault injection (QA-03 B) | **Passed in the same run with a different attempt and event ID.** During the broker outage, submit returned HTTP 200, grade was persisted and the outbox stayed pending in all four polls. After restart the outbox was marked published and the same activity was found in SQL and HTTP. Both stopped services were restored. Publisher confirms are still absent. [QA-03 log](evidence/qa03-fault-injection-20261122-134619.txt) |
| k6 (QA-04) | **Passed on the Windows Compose stack, 2026-11-22.** Preflight passed. The 50 VU / 60 s run completed with exit 0, 5,793 requests at 95.76 req/s, p95 29.18 ms, 0 HTTP failures and 0 check failures. p99 was 572.13 ms. [Preflight and environment](evidence/qa04-k6-20261122-preflight.txt) · [Console](evidence/qa04-k6-20261122-run.txt) · [Summary JSON](evidence/qa04-k6-20261122-summary.json) |
| Historical documentation check | All 9 Mermaid blocks parsed with Mermaid 11. All 24 relative links and heading fragments resolved. Git whitespace checks passed for the modified files and the new DDD document. Mermaid rendering was outside the syntax check. |
