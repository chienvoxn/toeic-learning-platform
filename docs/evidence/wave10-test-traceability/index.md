# Ma trận truy vết kiểm thử Wave 10

Nền ma trận: `8c534ba0445e7570f78c3e68e5adcc1cbadd7dfa`. Bằng chứng thực chạy lấy từ T1-4, CI và T2.

## Nguồn

- `contract@v1` — `wave10-contract-freeze.md`, áp dụng ghi đè §0.1 và §0.2.
- `10D-0@v5` — `pipeline/specs/10D-0/v5.md`.
- `10F@v4` — `pipeline/specs/10F/v4.md`.
- `T1@v4` — `pipeline/specs/T1/v4.md`.

## Cách đọc

- MAPPED xác định test hoặc job hiện có. GAP liệt kê phần bằng chứng cần bổ sung, kể cả khi đã có test cho một phần của hàng.
- PASS ghi SHA và lệnh/job thực chạy. NOT_RUN ghi lý do thiếu bằng chứng theo tiêu chí của hàng. SHA ở hàng NOT_RUN là nền đối chiếu hoặc SHA T2 liên quan.
- U là đơn vị, I là tích hợp, F là frontend, G là Gateway, R là runtime, CI là cổng pipeline. Các mục ★ dùng PostgreSQL thật theo v5.
- YouTube thật chuyển sang T2 theo T1 §1. Hàng checkpoint nối tới T2 và nằm ngoài số MAPPED có test hiện có.
- Ca 413 chunked tại connector và ca giới hạn Gateway có các khóa riêng. Bằng chứng smoke CI và Full local được ghi riêng theo lượt CI và T1-4.

## Danh mục hiện tại

| Tệp | Hàng | MAPPED | GAP | PASS | NOT_RUN | SKIPPED | FAIL |
|---|---:|---:|---:|---:|---:|---:|---:|
| [content](content.md) | 116 | 116 | 0 | 116 | 0 | 0 | 0 |
| [interaction](interaction.md) | 51 | 51 | 0 | 51 | 0 | 0 | 0 |
| [identity](identity.md) | 5 | 5 | 0 | 5 | 0 | 0 | 0 |
| [assessment](assessment.md) | 4 | 4 | 0 | 4 | 0 | 0 | 0 |
| [membership](membership.md) | 4 | 4 | 0 | 4 | 0 | 0 | 0 |
| [vocabulary](vocabulary.md) | 4 | 4 | 0 | 4 | 0 | 0 | 0 |
| [frontend](frontend.md) | 42 | 40 | 2 | 37 | 5 | 0 | 0 |
| [gateway](gateway.md) | 8 | 8 | 0 | 7 | 1 | 0 | 0 |
| [runtime](runtime.md) | 55 | 52 | 3 | 49 | 6 | 0 | 0 |
| **Tổng** | 289 | 284 | 5 | 277 | 12 | 0 | 0 |

### GAP và NOT_RUN còn lại

- [frontend](frontend.md) · contract@v1 · FE-RESPONSIVE · chính (GAP / NOT_RUN). jsdom không kiểm được bố cục thực. T2 8c534ba0 E2E-22 LIMITED(tool): ao browser không đổi viewport; chưa có bằng chứng ở 320/768/1280.
- [frontend](frontend.md) · contract@v1 · FE-A11Y · chính (GAP / NOT_RUN). jsdom không đo được độ tương phản thực. T2 8c534ba0 E2E-22 LIMITED(tool): ao browser không đo tương phản; chưa có bằng chứng cho tiêu chí contrast.
- [frontend](frontend.md) · contract@v1 · YT-VIEWPORT · chính (MAPPED / NOT_RUN). Cột Test chưa có ca đo iframe 200×200. T2 E2E-25 NOT_RUN NEEDS_KEY.
- [frontend](frontend.md) · contract@v1 · YT-MEDIA · chính (MAPPED / NOT_RUN). Cột Test chưa có ca xác minh tải, phát nền, audio-only và bản sao video. T2 E2E-25 NOT_RUN NEEDS_KEY.
- [frontend](frontend.md) · contract@v1 · YT-ENTITLEMENT · chính (MAPPED / NOT_RUN). Cột Test chưa có ca phát YouTube nhúng cho FREE và PRO. T2 E2E-25 NOT_RUN NEEDS_KEY.
- [gateway](gateway.md) · T1@v4 · RATE-SHARED · chính (MAPPED / NOT_RUN). CI run 46930686947 — Validate Docker Compose and JavaScript kiểm vùng giới hạn dùng chung; T1-4 R16 xác nhận 429. Thiếu assertion phục hồi sau cửa sổ (AT-R01).
- [runtime](runtime.md) · contract@v1 · AT-P24 · chính (GAP / NOT_RUN). Proxy Vite chưa chạy. T2 8c534ba0 E2E-05 LIMITED(tool) cho gia hạn và mất mạng; phát và tua đã được quan sát qua Gateway.
- [runtime](runtime.md) · contract@v1 · AT-R01 · chính (GAP / NOT_RUN). Thiếu assertion đăng nhập thành công sau cửa sổ rate-limit. R16 chỉ kiểm 429; T2 8c534ba0 E2E-02 ghi nhận 429 và thời gian chờ.
- [runtime](runtime.md) · contract@v1 · YT-LIVE · checkpoint T2 (MAPPED / NOT_RUN). T2 8c534ba0 E2E-25: NOT_RUN NEEDS_KEY. YouTube giữ tắt vì thiếu khóa API.
- [runtime](runtime.md) · T1@v4 · CONFIG-CANARY · chính (GAP / NOT_RUN). Thiếu ca .env canary trong checkout ở SHA nghiệm thu. test_compose.py kiểm biến canary từ môi trường cha và COMPOSE_DISABLE_ENV_FILE. T1-2 có lượt canaryExcluded=True trên b53f7921.
- [runtime](runtime.md) · T1@v4 · CI-PYTHON · chính (MAPPED / NOT_RUN). CI run 46930686947 — T1 Python Regression Tests (Full Stack) PASS, chờ 65 giây giữa 4 script. CI chạy Listening smoke trước job Python; chỉ lượt T1-4 cục bộ chạy Listening smoke sau nhóm hồi quy.
- [runtime](runtime.md) · 10F@v4 · BASIC-LOAD · chính (MAPPED / NOT_RUN). Chưa có lượt chạy listening_basic_load.py trên SHA nghiệm thu trong báo cáo T1-4 hoặc T2.

## Tổng hợp thực chạy T1-4 (`39ce1b8736a4d59771b9db3976c141bc0c79bbe6`)

- **CI trên SHA T1-4**: [run 46930686947](https://github.com/chienvoxn/toeic-learning-platform/actions/runs/46930686947), 20/20 jobs PASS. Báo cáo T1-4 cũng dẫn run 46857669642 của #103 (19/19 jobs, SHA ebfd40bfae2657a13e77024d00607be1584ff9ba).
- **P1a (Java mặc định + `toeic-t1` DB)**: **PASS** (6/6 service mặc định, Content Listening DB 107/107, QuizAuthoringTest 5/5, Interaction DB 47/47, Vocabulary DB 8/8, Flyway `*IT` 5/5 service, `Skipped: 0` ở các lượt có DB).
- **P1b (F02 RabbitMQ + PG)**: **PASS** (`scripts/t1/f02.ps1 run`, exit 0).
- **P2 (Frontend, Node legacy, Compose tĩnh, Gateway)**:
  - Frontend (`frontend/`): **PASS** (48 files, 416 tests, typecheck, lint, build).
  - Node legacy (`web/app.js`, `tests/*.test.cjs`): **PASS** (10/10, 29/29, 9/9).
  - Compose `config-check`: **PASS**.
  - Gateway `nginx -t` cục bộ: **PASS** (exit 0, `syntax is ok`, `test is successful`, `nginx@sha256:65645c7bb6a0661892a8b03b89d0743208a18dd2f3f17a54ef4b76fb8e2f2a10`; CI `Validate Gateway Nginx configuration` PASS).
- **P3 (`toeic-e2e` Full, `http://127.0.0.1:18088`)**:
  - `TOEIC_E2E=1 python -B tests/_compose.py`: **PASS 15/15** (`smoke.py` 10/10, `test_quota_concurrency.py` 2/2, `test_concurrent_submit.py` `QA-02` 1/1, `test_fault_injection.py` `A`/`B` 2/2).
  - `tests/listening_runtime_smoke.py --local --base-url http://127.0.0.1:18088`: **PASS** (30/30 R01–R30 với stdout mặc định cp1258; đóng finding `T1-2-P3-01`).
- **Ngoài phạm vi T1 (chuyển T2)**: YouTube thật, `FE-A11Y` (contrast), `FE-RESPONSIVE` (layout).


## T2 (8c534ba0)

Báo cáo T2 chạy trên SHA nền đầy đủ ở trên. E2E-01 đến E2E-24 có 14 ca PASS đầy đủ, 9 ca PASS một phần kèm LIMITED(tool), và E2E-04 chỉ LIMITED(tool). E2E-M1 (#105) và E2E-M2 (#106) PASS.

- E2E-03/04/06/10: hộp thoại chọn tệp native. E2E-05: gia hạn liên tục và phục hồi mất mạng.
- E2E-15: nộp lại hoặc hết hạn attempt. E2E-17: đổi nguồn bài PRIVATE. E2E-18: API non-owner và mất quyền. E2E-20: Range 410 và log kiểm duyệt dẫn R22.
- E2E-22: đổi viewport và đo tương phản. E2E-24: JWT hết hạn/401.
- E2E-25: NOT_RUN NEEDS_KEY. YouTube giữ tắt.

## Kết luận

**T1: ĐẠT CÓ ĐIỀU KIỆN (còn 5 hàng GAP)**. Danh mục trên ghi đầy đủ 12 hàng NOT_RUN. Nguồn thực chạy: `pipeline/reports/T1/summary.md` và `pipeline/reports/T2/summary.md`. Lượt canary trên SHA cũ được ghi ở `pipeline/reports/T1/run-local.md`.
