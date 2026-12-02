# Ma trận truy vết kiểm thử Wave 10

Worker Codex · T1-1 · baseline `ae7e18cd0ed03d6fae45fb2fd83eaa89d252fc8e`. Phạm vi xác minh tĩnh gồm đặc tả, assertion và cấu hình job.

## Nguồn

- `contract@v1` — `wave10-contract-freeze.md`, áp dụng ghi đè §0.1 và §0.2.
- `10D-0@v5` — `pipeline/specs/10D-0/v5.md`.
- `10F@v4` — `pipeline/specs/10F/v4.md`.
- `T1@v4` — `pipeline/specs/T1/v4.md`.

## Cách đọc

- MAPPED xác định test hoặc job hiện có. GAP liệt kê phần bằng chứng cần bổ sung, kể cả khi đã có test cho một phần của hàng.
- NOT_RUN áp dụng cho mọi hàng ở T1-1. SHA chỉ baseline đọc mã. T1-2 ghi kết quả thực chạy, T1-4 hợp nhất theo SHA nghiệm thu.
- U là đơn vị, I là tích hợp, F là frontend, G là Gateway, R là runtime, CI là cổng pipeline. Các mục ★ dùng PostgreSQL thật theo v5.
- YouTube thật chuyển sang T2 theo T1 §1. Hàng checkpoint nối tới T2 và nằm ngoài số MAPPED có test hiện có.
- Ca 413 chunked tại connector và ca giới hạn Gateway có các khóa riêng. Bằng chứng smoke CI và Full local được ghi riêng ở lượt chạy của T1-2.

## Danh mục và GAP cho T1-3

- [content](content.md) — 116 hàng, 87 MAPPED, 29 GAP.
  - `contract@v1 · AT-M09`, `contract@v1 · AT-M17`, `contract@v1 · AT-M18`, `contract@v1 · AT-M20`, `contract@v1 · AT-M28`, `contract@v1 · AT-P07`, `contract@v1 · AT-P09`, `contract@v1 · AT-P16`, `contract@v1 · AT-P19`, `contract@v1 · AT-A01`, `10D-0@v5 · AT-X03`, `10D-0@v5 · AT-X06`, `contract@v1 · QUYEN-01`, `contract@v1 · QUYEN-02`, `contract@v1 · QUYEN-03`, `contract@v1 · QUYEN-04`, `contract@v1 · QUYEN-05`, `contract@v1 · QUYEN-06`, `contract@v1 · QUYEN-07`, `contract@v1 · QUYEN-08`, `contract@v1 · QUYEN-09`, `contract@v1 · QUYEN-10`, `contract@v1 · QUYEN-11`, `contract@v1 · QUYEN-12`, `10D-0@v5 · QUYEN-01`, `T1@v4 · X03-ORDER`, `T1@v4 · X03-CHUNKED`, `T1@v4 · INTERNAL-FIXTURE`, `10D-0@v5 · AT-X43 · Content`.
- [interaction](interaction.md) — 51 hàng, 45 MAPPED, 6 GAP.
  - `contract@v1 · QUYEN-13`, `contract@v1 · QUYEN-14`, `10D-0@v5 · QUYEN-02`, `10D-0@v5 · QUYEN-03`, `10D-0@v5 · QUYEN-04`, `T1@v4 · PUBLIC-FIXTURE`.
- [identity](identity.md) — 5 hàng, 5 MAPPED, 0 GAP.
- [assessment](assessment.md) — 4 hàng, 4 MAPPED, 0 GAP.
- [membership](membership.md) — 4 hàng, 4 MAPPED, 0 GAP.
- [vocabulary](vocabulary.md) — 4 hàng, 4 MAPPED, 0 GAP.
- [frontend](frontend.md) — 42 hàng, 23 MAPPED, 19 GAP.
  - `contract@v1 · AT-F02`, `10D-0@v5 · AT-X18`, `10D-0@v5 · AT-X34`, `10D-0@v5 · AT-X36`, `contract@v1 · FE-ROUTES`, `contract@v1 · FE-ADAPTER`, `contract@v1 · FE-ERRORS`, `contract@v1 · FE-RESPONSIVE`, `contract@v1 · FE-A11Y`, `10D-0@v5 · DICT-SCOPE`, `10D-0@v5 · DICT-PROGRESS`, `10D-0@v5 · DICT-NORMALIZE`, `10D-0@v5 · DICT-PRIVATE`, `10D-0@v5 · DICT-VERSION`, `contract@v1 · YT-VIEWPORT`, `contract@v1 · YT-AUTOPLAY`, `contract@v1 · YT-MEDIA`, `contract@v1 · YT-ENTITLEMENT`, `T1@v4 · PUBLIC-CONSUMER`.
- [gateway](gateway.md) — 8 hàng, 2 MAPPED, 6 GAP.
  - `contract@v1 · AT-A03`, `contract@v1 · AT-X02`, `contract@v1 · QUYEN-15`, `10D-0@v5 · QUYEN-05`, `T1@v4 · NGINX`, `T1@v4 · RATE-SHARED`.
- [runtime](runtime.md) — 55 hàng, 46 MAPPED, 8 GAP, 1 checkpoint T2.
  - `contract@v1 · AT-P24`, `contract@v1 · AT-R01`, `contract@v1 · AT-R02`, `T1@v4 · CONFIG-CANARY`, `T1@v4 · REGRESSION-SKIP`, `T1@v4 · CI-LEGACY`, `T1@v4 · CI-F02`, `T1@v4 · CI-PYTHON`.

## Tổng hợp thực chạy T1-4 (`39ce1b8736a4d59771b9db3976c141bc0c79bbe6`)

- **CI (`develop-micro`, run `46857669642`)**: 19/19 jobs **PASS** (gồm 6 service build, Content/Interaction/Vocabulary DB, Flyway chain, `T1 Node Legacy Tests`, `T1 F02 Integration Tests`, `Frontend React Verification`, `Validate Gateway Nginx configuration`, `Validate Docker Compose and JavaScript`, `listening-runtime-smoke`).
- **P1a (Java mặc định + `toeic-t1` DB)**: **PASS** (6/6 service mặc định, Content Listening DB 107/107, QuizAuthoringTest 5/5, Interaction DB 47/47, Vocabulary DB 8/8, Flyway `*IT` 5/5 service, `Skipped: 0` ở các lượt có DB).
- **P1b (F02 RabbitMQ + PG)**: **PASS** (`scripts/t1/f02.ps1 run`, exit 0).
- **P2 (Frontend, Node legacy, Compose tĩnh, Gateway)**:
  - Frontend (`frontend/`): **PASS** (48 files, 416 tests, typecheck, lint, build).
  - Node legacy (`web/app.js`, `tests/*.test.cjs`): **PASS** (10/10, 29/29, 9/9).
  - Compose `config-check`: **PASS**.
  - Gateway `nginx -t` cục bộ: **NOT_RUN** (thiếu image `nginx:1.27-alpine`, chưa được phép pull; có CI `Validate Gateway Nginx configuration` PASS).
- **P3 (`toeic-e2e` Full, `http://127.0.0.1:18088`)**:
  - `tests/smoke.py --local`: **PASS** (10/10).
  - `tests/test_quota_concurrency.py --local`: **PASS**.
  - `tests/test_concurrent_submit.py --local`: **FAIL** (exit 2, lỗi preflight Compose thiếu `DB_PASSWORD`).
  - `tests/test_fault_injection.py --local`: **FAIL** (exit 1, lỗi preflight Compose thiếu `DB_PASSWORD`).
  - `tests/listening_runtime_smoke.py --local`: **PASS** (30/30 R01–R30 với stdout mặc định cp1258; đóng finding `T1-2-P3-01`).
- **Ngoài phạm vi T1 (chuyển T2)**: YouTube thật, `FE-A11Y` (contrast), `FE-RESPONSIVE` (layout).
