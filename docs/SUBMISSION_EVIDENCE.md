# Bộ bằng chứng nộp KTPM / KTHDV

## DEF-F5 QA-01 to QA-04 (17/12/2026 ICT)

Measurements are for `741ef5d7e7ae86b999eaaf80be868567e8c80f9e`. See the [image and evidence manifest](evidence/741ef5d.md) and [six-field quality scenarios](EXAM_ARCHITECTURE.md#quality-attribute-scenarios).

| Scenario | Result against the project target | Evidence |
|---|---|---|
| QA-01 Security/RBAC | **PASS.** Valid Learner JWT received HTTP 403 on quiz creation. All quiz rows 56 to 56 and fixture-title rows 0 to 0. Teacher/Admin creation returned 200. Owner attempt read 200, unrelated Learner/Admin reads 404, FREE Premium start 403 and PRO Premium start 200. | [Runtime log](evidence/qa01-security-rbac-741ef5d.txt) |
| QA-02 Concurrent submit | **PASS.** 10/10 HTTP 200, identical `GRADED` response with score 0/1. SQL confirmed the graded snapshot and one `AttemptGraded` row. | [Runtime log](evidence/qa02-concurrent-submit-741ef5d.txt) |
| QA-03 Availability | **PASS in CI.** 2/2 isolated outage cases returned HTTP 200 and persisted grades. A observed one ready message with zero consumers. B observed `published=false` while RabbitMQ was stopped. The same event was visible in both databases and the authenticated activity API within 60 s (A 11.273 s and B 5.124 s from Compose restoration). | [CI fault injection log](evidence/qa03-fault-injection-ci-741ef5d.txt) |
| QA-04 Performance | **PASS.** 50 VUs for 60 s with 500 ms think time. p95 72.80 ms against < 500 ms, 0/5,755 failed HTTP requests against < 1%, and 17,265/17,265 validation checks passed. | [k6 console](evidence/qa04-k6-run-741ef5d.txt) ? [JSON summary](evidence/qa04-k6-summary-741ef5d.json) |

### DEF-F5 Browser UI

The Browser panel remained signed out on the demo origin. The following authenticated checks require demo sign-in; screenshots were not captured.

| Browser check | Result |
|---|---|
| Teacher vocabulary card add, edit, delete and reorder with immediate refresh; CSV export; valid and invalid CSV import | NOT_RUN |
| Play personal deck add and edit with immediate refresh | NOT_RUN |
| Learner profile password change confirmation | NOT_RUN |
| Play profile Vietnamese level labels and absent Design System Preview button | NOT_RUN |

## Exam upgrade evidence — 24/11/2026 ICT

The local runs cover the Admin/Profile code on `feature/exam-eve-upgrade` above submission baseline `0112dc7`. Files contain selected assertion lines or status output, with capture/source timestamps and sensitive values excluded.

| File | Result and scope |
|---|---|
| [Content Maven with PostgreSQL](evidence/exam-upgrade-20261124-122302-content-maven.txt) | 5 PASS, 0 FAIL, 0 SKIPPED on PostgreSQL 17.12 |
| [Admin API and Edge](evidence/exam-upgrade-20261124-122302-live-admin-edge.txt) | 16 PASS, including Admin session restore, permission gates, moderation and historical grade |
| [Frontend TAP](evidence/exam-upgrade-20261124-122302-frontend.txt) | 48 PASS, 0 FAIL, 0 SKIPPED |
| [Smoke](evidence/exam-upgrade-20261124-122302-smoke.txt) | 10 PASS, including FREE/PRO, grade and broker delivery |
| [RBAC, Profile and ownership](evidence/exam-upgrade-20261124-122302-rbac-profile.txt) | 5 new PASS covering three workspaces and denied Teacher writes; three prior assertion lines are quoted for cross-reference |
| [Compose and Gateway](evidence/exam-upgrade-20261124-122302-compose-gateway.txt) | 12 services running, six healthy backing services and three HTTP 200 probes, with running image IDs |

[Validation scope](VALIDATION_STATUS.md) · [Actions for the upgrade branch](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions?query=branch%3Afeature%2Fexam-eve-upgrade).

## Historical baseline and local integration evidence — 24/11/2026

- **Code baseline:** [`2e2681eab644f805f6765bb2969126a641088020`](https://github.com/chienvoxn/toeic-learning-platform-microservices/commit/2e2681eab644f805f6765bb2969126a641088020), branch `refactor/remaining-layered-services`.
- **GitHub CI:** [Microservices MVP CI run #7](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions/runs/45244105920), **6/6 PASS**, triggered by push. CI does **not** itself execute external F-02 or QA-03 tests.
- **F-02 local integration (checkout `ff9955b`):** PostgreSQL **1/1 PASS**, RabbitMQ **4/4 PASS** (additional routed-ACK **1/1 PASS**), combined Assessment and Interaction handoff **2/2 PASS**. Terminal logs were reviewed; complete raw Maven logs **not yet archived** in Git, so do not present these as CI jobs.
- **QA-03 A/B (checkout `ff9955b`):** [24/11 fault injection log](evidence/qa03-fault-injection-20261124-011437.txt) includes Git HEAD, HTTP 200 during both outages, stored grades, matching event IDs across Outbox / Interaction SQL / authenticated API, **A=PASS, B=PASS**, all 12 services restored and exit code 0. Submit-to-activity measurements: **A 29.36 s, B 32.14 s**. These do not have the same starting point as older post-restoration measurements. The outage B warning count was 0; no claim about the number of actual retries.
- **Delivery guarantee:** Publisher uses correlated confirms and mandatory returns. Broker ACK plus SQL `published=true` update are non-atomic; duplicate messages can occur, and Interaction deduplicates on event ID. Describe this as *at-least-once with idempotent processing*, not exactly-once delivery. [ADR-003](ADR_MVP.md#adr-003--rabbitmq--transactional-outbox).

### Historical evidence retained with original timestamps and SHA


Revision mã đã xác minh trên GitHub là `730dd5cca4a9f8690720b4379bda8458e64707e0`, nhánh `refactor/remaining-layered-services`. CI 45022782408 hoàn tất thành công 6/6 job ngày 22/11/2026 lúc 19:32:34 ICT (12:32:34 UTC theo GitHub). Các số đo QA bên dưới thuộc các lần chạy lịch sử. SHA là checkout được ghi trong log, trừ QA-02 thiếu metadata này. [Revision](https://github.com/chienvoxn/toeic-learning-platform-microservices/commit/730dd5cca4a9f8690720b4379bda8458e64707e0) · [CI](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions/runs/45022782408) · [Phạm vi validation](VALIDATION_STATUS.md).

## QA-01–04

| Kịch bản | Thời điểm gốc và SHA | Cam kết và kết quả quan sát | Giới hạn phép thử |
|---|---|---|---|
| QA-01 · Security/RBAC | 22/11/2026 18:33:41.512–18:34:01.342 ICT (UTC+7), checkout `aa43453` | **PASS.** Learner tạo đề bị 403, tổng số đề 2 → 2 và số đề mang tiêu đề thử 0 → 0. Teacher/Admin mỗi vai trò tạo được một đề. Admin cấp Teacher thành công, Learner/Teacher bị từ chối khi cấp quyền. Owner đọc attempt 200, Learner/Admin khác nhận 404. Cùng đề Premium, FREE nhận 403 và số attempt 0 → 0, PRO demo nhận 200 và 0 → 1. | Một lượt với dữ liệu thử chuyên biệt trên stack Compose đang chạy, dùng API và COUNT SQL. Demo PRO bật, Admin thử đã vô hiệu hóa đăng nhập. Chỉ bao phủ các quyền và tài nguyên đã kiểm tra. [Log QA-01](evidence/qa01-security-rbac-aa43453.txt) |
| QA-02 · Concurrent submit | 22/11/2026 06:40:35.606254 UTC (13:40:35 ICT), SHA checkout và image chưa ghi | **PASS cho lượt ghi log.** 10/10 submit trả 200 và cùng kết quả `GRADED` 0/3. SQL xác nhận điểm snapshot và đúng một dòng `AttemptGraded`. Độ trễ quan sát 65,9–298,2 ms. | Một attempt, 10 request, một stack Windows/Compose. Chưa gắn được kết quả với revision nộp. [Log QA-02](evidence/qa02-concurrent-submit.txt) |
| QA-03 · Availability | 22/11/2026 06:46:20.379–06:47:45.340 UTC (13:46–13:47 ICT), checkout `f191b7a` | **PASS A/B.** A dừng Interaction, submit 200/94,0 ms, queue ready 0 → 1 và 0 consumer. B dừng RabbitMQ, submit 200/93,0 ms và Outbox giữ `published=false` trong 4 poll. Cả hai lưu điểm ngay khi dependency ngừng. Từ lúc Compose báo running/healthy đến poll đầu thấy cùng `eventId` qua SQL và API là 12,697 s (A, poll 5) và 16,169 s (B, poll 6), dưới cửa sổ 60 s. | Hai lỗi tách riêng trên một stack, Assessment và DB của nó hoạt động. Thời gian dựa trên poll quan sát, phụ thuộc chu kỳ poll. Publisher confirms chưa được triển khai. [Log QA-03](evidence/qa03-fault-injection-20261122-134619.txt) |
| QA-04 · Performance | 22/11/2026 13:53:11.465629–13:54:12.438345 ICT (UTC+7), checkout `19aa006` | **PASS theo ngưỡng dự án.** 50 VU / 60 s, 5.793 request, 95,76 req/s, p95 29,18 ms (< 500 ms), HTTP lỗi 0/5.793 (< 1%), check lỗi 0/17.379. p50 6,75 ms, p90 18,08 ms, p99 572,13 ms. | Một lượt k6 v2.4.0, Windows 11 và Docker Desktop trên cùng máy với Gateway, 500 ms think time, hai quiz seed, GET danh mục công khai qua loopback, không đăng nhập. Ngưỡng 500 ms áp dụng cho p95. Phạm vi đo là đường đọc danh mục và không đại diện cho submit, tải hỗn hợp hay production. [Môi trường và preflight](evidence/qa04-k6-20261122-preflight.txt) · [Console](evidence/qa04-k6-20261122-run.txt) · [JSON](evidence/qa04-k6-20261122-summary.json) |

### Biểu đồ QA-04

![Biểu đồ QA-04 với các phân vị độ trễ, ngưỡng p95, tỷ lệ HTTP lỗi và check lỗi](figures/qa04-k6-20261122.png)

*Hình QA-04. Biểu đồ dựng từ `http_req_duration`, `http_req_failed`, `http_reqs` và `checks` trong summary JSON. Trục độ trễ dùng thang log để thấy cả p50 và p99. Tỷ lệ HTTP lỗi dùng `http_req_failed.value`, đối chiếu với các bộ đếm và console. Số liệu giữ nguyên phiên chạy ghi ở bảng.*

## Sơ đồ cho báo cáo

### Bộ hình DEF-F4

Baseline mã và migration: **d68538e14bf4cf868530427acec9d6424996c4b2** (source-verified). Bộ DEF-F4 có 15 PNG, gồm 10 hình ERD cho 7 database. Số lượng container tại 18088 lấy từ quan sát DEF-A ngày 17/12/2026 (giờ Việt Nam); SHA image của stack chưa được xác nhận.

| Hình | Chú thích | Nguồn Mermaid |
|---|---|---|
| [C4 L1](figures/v2/c4-l1.png) | Vai trò Learner, Teacher, Admin và Gemini tùy chọn. | [Mermaid](EXAM_ARCHITECTURE.md#3-arc42--context-and-scope-c4-level-1) |
| [C4 L2](figures/v2/c4-l2.png) | React, Expo, legacy web, Gateway, 7 dịch vụ, 7 DB, RabbitMQ và Gemini. | [Mermaid](EXAM_ARCHITECTURE.md#5-arc42--building-block-view-c4-level-2) |
| [Deployment](figures/v2/deployment.png) | 16 container trong base Compose và quan sát 14 container tại 18088 theo DEF-A. | [Mermaid](EXAM_ARCHITECTURE.md#7-arc42--deployment-view-docker-compose) |
| [Sequence Vocabulary → XP](figures/v2/vocabulary-xp.png) | Outbox, xác nhận publish, retry, chống cấp XP lặp và DLQ. | [Mermaid](EXAM_ARCHITECTURE.md#vocabulary-review-and-xp) |
| [Class diagram RBAC](figures/v2/rbac.png) | Role, permission, JWT, Listening V4, ownership và moderation. | [Mermaid](REPORT_TEMPLATE.md#class-diagram-for-rbac) |
| [ERD Identity](figures/v2/erd-identity.png) | Người dùng và các bảng gán role/permission. | [Mermaid](REPORT_TEMPLATE.md#identity_db) |
| [ERD Content](figures/v2/erd-content.png) | Quiz, provenance, import và media registry. | [Mermaid](REPORT_TEMPLATE.md#content_db) |
| [ERD Content Listening](figures/v2/erd-content-listening.png) | Lesson, media, quota, transcript, moderation và bài tập. | [Mermaid](REPORT_TEMPLATE.md#content-listening) |
| [ERD Assessment](figures/v2/erd-assessment.png) | Attempt, snapshot, quota và outbox. | [Mermaid](REPORT_TEMPLATE.md#assessment_db) |
| [ERD Interaction](figures/v2/erd-interaction.png) | Review, activity, tiến độ và bài tập Listening. | [Mermaid](REPORT_TEMPLATE.md#interaction_db) |
| [ERD Interaction Gamification](figures/v2/erd-interaction-game.png) | Event dedup, XP, streak, badge và mục tiêu ngày. | [Mermaid](REPORT_TEMPLATE.md#interaction-gamification) |
| [ERD Membership](figures/v2/erd-membership.png) | Plan và membership. | [Mermaid](REPORT_TEMPLATE.md#membership_db) |
| [ERD Vocabulary Catalog](figures/v2/erd-vocabulary.png) | Deck, card, quyền tác giả, vòng đời và audit. | [Mermaid](REPORT_TEMPLATE.md#vocabulary_db) |
| [ERD Vocabulary Study](figures/v2/erd-vocabulary-study.png) | Tiến độ, lịch sử ôn, lưu thẻ và outbox. Deck và flashcard được lặp lại ở dạng PK để đọc FK. | [Mermaid](REPORT_TEMPLATE.md#vocabulary-study-and-saved-cards) |
| [ERD Chatbot](figures/v2/erd-chatbot.png) | Hội thoại, turn, message và kho tri thức pgvector. | [Mermaid](REPORT_TEMPLATE.md#chatbot_db) |

Để tái tạo, lưu nguyên khối Mermaid từ mục được liên kết thành một file .mmd trong thư mục tạm. Dùng Mermaid với theme neutral, font Arial, nền trắng, khung cách mép 24 pixel và xuất PNG ở tỷ lệ 2×. Với Content, Interaction và Vocabulary, có thể dàn các thành phần liên thông theo cạnh FK thành hàng dưới tên database để phù hợp trang in. Bộ hình này được render từ Mermaid có sẵn trong tiện ích VS Code OpenAI ChatGPT 26.1106.51428 bằng Chrome headless. Có thể dùng Mermaid CLI trong môi trường tài liệu riêng, ví dụ `mmdc -i figure.mmd -o figure.png -t neutral -b white -s 2` (bố cục có thể thay đổi theo phiên bản render và font).

### Hình lịch sử

Các PNG nằm trực tiếp trong figures/ được lưu theo lô ghi nhận tại commit **ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8**. Các hình kiến trúc phản ánh phiên bản năm service và năm DB. Các link nguồn bên dưới trỏ tới revision của lô hình. Biểu đồ QA-04 có nguồn từ lần đo k6.

| Hình lịch sử | Chú thích | Nguồn |
|---|---|---|
| [C4 L1](figures/c4-l1.png) | Context tại baseline lịch sử. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/EXAM_ARCHITECTURE.md#3-arc42--context-and-scope-c4-level-1) |
| [C4 L2](figures/c4-l2.png) | Gateway, năm service, năm DB và RabbitMQ. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/EXAM_ARCHITECTURE.md#5-arc42--building-block-view-c4-level-2) |
| [Deployment](figures/deployment.png) | Compose tại baseline lịch sử. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/EXAM_ARCHITECTURE.md#7-arc42--deployment-view-docker-compose) |
| [Class diagram RBAC](figures/rbac.png) | User–Role–Permission trước Listening V4. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/REPORT_TEMPLATE.md#class-diagram-for-rbac) |
| [ERD Identity](figures/erd-identity.png) | Schema Identity lịch sử. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/REPORT_TEMPLATE.md#identity_db--identity) |
| [ERD Content](figures/erd-content.png) | Schema Content lịch sử. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/REPORT_TEMPLATE.md#content_db--content) |
| [ERD Assessment](figures/erd-assessment.png) | Schema Assessment lịch sử. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/REPORT_TEMPLATE.md#assessment_db--assessment) |
| [ERD Interaction](figures/erd-interaction.png) | Schema Interaction lịch sử. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/REPORT_TEMPLATE.md#interaction_db--interaction) |
| [ERD Membership](figures/erd-membership.png) | Schema Membership lịch sử. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/REPORT_TEMPLATE.md#membership_db--membership) |
| [C4 L3 Assessment](figures/c4-l3-assessment.png) | Thành phần và hướng phụ thuộc trong Assessment. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/EXAM_ARCHITECTURE.md#c4-level-3--assessment-components) |
| [Sequence QA-03](figures/qa03-recovery.png) | Hai nhánh phục hồi qua Outbox. | [Mermaid tại revision lịch sử](https://github.com/chienvoxn/toeic-learning-platform/blob/ceedf1de2fc0974e5f31cc0f3a6eb824f16186f8/docs/EXAM_ARCHITECTURE.md#qa-03-availability-and-recovery) |
| [QA-04 k6](figures/qa04-k6-20261122.png) | Độ trễ, lỗi HTTP và check lỗi từ lần đo 22/11/2026. | [Nguồn kết quả](#biểu-đồ-qa-04) |

## Ảnh và diễn tập demo

Khi rehearsal trên stack sẵn sàng, chụp trực tiếp các khung dưới đây. Ghi timestamp có múi giờ, checkout SHA và nguồn hình cho từng ảnh. Che mật khẩu, JWT, Authorization header, cấu hình resolved và dữ liệu cá nhân trước khi đưa vào báo cáo.

1. `docker compose ps -a` và probe danh mục qua Gateway sau readiness.
2. Learner làm đề FREE, màn hình kết quả có `GRADED` và lịch sử.
3. Cùng đề Premium trước và sau khi kích hoạt PRO demo.
4. Admin cấp Teacher và Teacher xuất bản đề sau lần đăng nhập mới.
5. Review và activity `ATTEMPT_GRADED`, đối chiếu attempt ID.

Các log Edge ghi kiểm thử UI trên dữ liệu thử. Bộ ảnh chạy toàn bộ kịch bản demo chưa được lưu trong hồ sơ. [Kịch bản bảo vệ](DEMO_SCRIPT_EXAM.md).
