# TOEIC Learning Platform — Microservices MVP

MVP bảo vệ KTPM/KTHDV trên nhánh [`develop-micro`](https://github.com/chienvoxn/toeic-learning-platform/tree/develop-micro). **source-verified tại `6d3a216`**. Base Compose có 16 container: sáu dịch vụ Spring Boot, Chatbot FastAPI, bảy PostgreSQL riêng, RabbitMQ và Nginx Gateway. React trong [frontend/](frontend/) là web chính tại `/`, Expo trong [play-app/](play-app/) phục vụ `/play/`, và [web/](web/) là web Vanilla JS legacy được duy trì. [Compose](docker-compose.yml) · [Kiến trúc](docs/EXAM_ARCHITECTURE.md) · [Ánh xạ hệ thống gốc](docs/ORIGINAL_REPO_MAPPING.md).

## 1. Chuẩn bị

- Mở Docker Desktop ở chế độ Linux containers và kiểm tra `docker compose version`. Chừa đủ tài nguyên để chạy đồng thời 16 container.
- Mở PowerShell tại **thư mục gốc repository**, nơi có `docker-compose.yml` và `.env.example`. Dùng trình duyệt cho demo. Python 3 chỉ cần cho smoke test. Dockerfile build sáu dịch vụ Java bằng Java 21 và Maven, Chatbot bằng Python 3.14, và hai frontend chính trong image Gateway.
- Tạo `.env` nếu chưa có, rồi mở file để cấu hình.

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

Thay `DB_PASSWORD`, `JWT_SECRET` (ít nhất 32 byte), `INTERNAL_SERVICE_KEY` và `RABBIT_PASSWORD` bằng giá trị riêng của máy demo. Giữ `ALLOW_DEMO_PLAN_CHANGE=true` để trình diễn FREE → PRO. Điền cả email và mật khẩu cho từng tài khoản cần cấp sẵn qua `DEMO_ADMIN_EMAIL` / `DEMO_ADMIN_PASSWORD` và `DEMO_TEACHER_EMAIL` / `DEMO_TEACHER_PASSWORD`. Dùng email demo riêng và mật khẩu từ 8 ký tự. Với email đã tồn tại, Identity cấp role khi khởi động nhưng giữ mật khẩu đã lưu. Giữ thông tin xác thực DB và broker tương ứng với volumes hiện có. `.env` được Git bỏ qua.

## 2. Khởi động từ repository root

```powershell
docker compose config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Compose config failed' }
docker compose up -d --build
if ($LASTEXITCODE -ne 0) { throw 'Compose startup failed' }
docker compose ps -a
```

Có thể dùng `powershell -ExecutionPolicy Bypass -File .\scripts\run-demo.ps1` cho các bước kiểm tra cấu hình và khởi động. Với máy đã có image ứng dụng phù hợp với revision demo, dùng `docker compose up -d --no-build` để khởi động từ image đó.

Cổng mặc định là `http://127.0.0.1:8088` cho web/API và `http://127.0.0.1:15672` cho RabbitMQ Management. Hai cổng bind loopback. RabbitMQ Management dùng `RABBIT_USER` và `RABBIT_PASSWORD` trong `.env`. Các cổng có thể đổi bằng `GATEWAY_PORT` và `RABBIT_UI_PORT`.

E2E dùng project riêng `toeic-e2e`, override [docker-compose.e2e.yml](docker-compose.e2e.yml) và hai cổng loopback 18088/15673. Từ `8ed885d`, Full có 16 container và chạy Chatbot ở chế độ `fake` với khóa Gemini để trống. Minimal có 8 container gồm Identity, Content, Interaction, ba DB tương ứng, RabbitMQ và Gateway. [Hướng dẫn wrapper E2E](scripts/e2e/README.md). **runtime-verified theo DEF-A**. Target 18088 quan sát được có 14 container, thiếu Chatbot và DB của nó. SHA image của target còn thiếu. [Chi tiết kiểm chứng](docs/VALIDATION_STATUS.md#def-a-verification-at-6d3a216).

## 3. Health và readiness

`docker compose ps -a` phải có 16 container đang chạy. Bảy PostgreSQL, RabbitMQ và Chatbot phải báo `healthy`. Healthcheck Chatbot gọi `/health` từ trong container. Gateway chặn đường health này từ bên ngoài. Kiểm tra thêm log Spring Boot và HTTP qua Gateway trước khi demo.

```powershell
$gatewayAddress = docker compose port gateway 8088
if ($LASTEXITCODE -ne 0 -or -not $gatewayAddress) { throw 'Gateway port unavailable' }
$gateway = 'http://' + $gatewayAddress.Trim()
$catalogUrl = "$gateway/ms/v1/contents/quizzes"
$deadline = (Get-Date).AddSeconds(90)
do {
    try {
        $catalog = Invoke-RestMethod -Uri $catalogUrl -TimeoutSec 5 -ErrorAction Stop
        if (@($catalog | Where-Object { $_.premium -eq $false }).Count -gt 0 -and
            @($catalog | Where-Object { $_.premium -eq $true }).Count -gt 0) {
            break
        }
    } catch {
        if ((Get-Date) -ge $deadline) { throw }
    }
    if ((Get-Date) -ge $deadline) { throw 'Expected FREE and PRO quizzes are unavailable' }
    Start-Sleep -Seconds 2
} while ($true)
$catalog | Select-Object title, part, premium
```

HTTP 200 và danh sách FREE/PRO xác nhận tuyến Gateway → Content. Đăng nhập rồi mở **Tổng quan**, **Luyện thi TOEIC** và **Tương tác** để kiểm tra lần lượt các tuyến đọc đã xác thực của Identity, Membership, Assessment và Interaction. Mở thêm danh sách bộ thẻ Vocabulary trong phiên đăng nhập và kiểm tra `/play/` tải được. Nếu có 502 hoặc container thoát, kiểm tra log theo dịch vụ và chạy lại probe sau khi dịch vụ sẵn sàng.

```powershell
docker compose logs --tail=100 identity-service content-service assessment-service interaction-service membership-service vocabulary-service chatbot-service
```

Dừng demo và giữ dữ liệu bằng `docker compose stop`.

## 4. Kịch bản demo Learner / Teacher / Admin

1. **Learner và Assessment.** Đăng ký tài khoản mới. Trong **Luyện thi TOEIC**, mở đề Part 5 FREE, chọn A/B/C/D và chờ lưu từng câu trước khi bấm **Nộp bài và chấm điểm**. Đối chiếu `GRADED`, điểm, lời giải và **Lịch sử làm bài**. QA-02 lưu bằng chứng gửi đồng thời cùng một attempt.
2. **FREE → PRO.** Khi còn FREE, mở đề Part 6 PRO và kiểm tra yêu cầu bắt đầu nhận HTTP 403. Vào **Gói thành viên → Kích hoạt PRO (Demo)**, quay lại và mở cùng đề. Đây là chuyển quyền demo tại chỗ, không có giao dịch thanh toán. Hạn mức demo là 10 lượt/ngày với FREE và 1.000 lượt/ngày với PRO.
3. **Interaction.** Trong **Tương tác**, chọn đề, nhập số sao và nhận xét, sau đó bấm **Lưu đánh giá**. Dùng **Làm mới** để tìm `ATTEMPT_GRADED` ứng với attempt vừa chấm. Assessment ghi điểm và Outbox trong transaction. Activity xuất hiện bất đồng bộ sau khi RabbitMQ giao sự kiện. [Log phục hồi QA-03](docs/evidence/qa03-fault-injection-20261122-134619.txt).
4. **Admin.** Đăng ký một Learner riêng làm tài khoản nhận quyền. Trong **Quản lý người dùng**, tìm theo tên hoặc email, chọn **Quản lý**, cấp vai trò **Giáo viên** và xác nhận. Tài khoản giữ vai trò Learner và nhận thêm quyền Teacher khi đăng nhập lại.
5. **Teacher.** Đăng nhập lại bằng tài khoản vừa được cấp quyền. Mở **Tạo đề**, nhập câu hỏi từ CSV đúng Part, lưu nháp và xuất bản. Chuyển sang Learner và làm mới danh mục để thấy đề. Teacher chỉ sửa được bản nháp do mình sở hữu. Learner thiếu `content:write` nhận HTTP 403 khi tạo đề. [Kịch bản bảo vệ 7–10 phút](docs/DEMO_SCRIPT_EXAM.md).
6. **Kiểm duyệt và hồ sơ.** Trong **Quản lý đề thi**, Admin có thể xem chi tiết, ẩn hoặc công khai lại đề. Learner vẫn xem kết quả cũ và có thể nộp lượt đã mở từ snapshot khi đề đang ẩn. Cả ba workspace có **Hồ sơ cá nhân** để đổi tên hiển thị và mật khẩu.

Chuẩn bị thêm một bài Listening đã duyệt, một gói import synthetic khớp Source Registry và một bộ thẻ để trình diễn Track V từ web đến `/play/`. Trong Interaction, kiểm tra XP sau khi review thẻ. [Trình tự và điều kiện demo](docs/DEMO_SCRIPT_EXAM.md).

Dùng email và tiêu đề dành riêng cho demo. Các bước trên tạo dữ liệu trong volumes. Những lỗi có chủ đích của QA-03 đã được lưu trong log và có thể trình bày từ evidence.

## 5. Kiểm tra và bằng chứng nộp

Smoke test thủ công sau readiness, dùng Python chuẩn và tạo một Learner riêng cho mỗi lần chạy.

```powershell
$env:GATEWAY_URL = $gateway
python tests/smoke.py
```

Smoke bao gồm đăng ký, lưu đáp án, nộp lặp, ownership, entitlement PRO khi bật demo và activity. Quota, concurrent submit, fault injection và k6 có kịch bản riêng dưới [tests](tests/).

Đối chiếu SHA bảo vệ với [Actions trên develop-micro](https://github.com/chienvoxn/toeic-learning-platform/actions?query=branch%3Adevelop-micro). **test-verified theo DEF-A tại `6d3a216`**. CI đạt 21/22 job, wrapper E2E đạt 32/33 ca. [Kết quả theo revision và baseline lịch sử](docs/VALIDATION_STATUS.md).

- [Audit KTPM/KTHDV](docs/FINAL_AUDIT_KTPM_KTHDV.md) và [bộ hình, số liệu QA-01–04](docs/SUBMISSION_EVIDENCE.md).
- [Kiến trúc ADD, arc42, C4 và QA](docs/EXAM_ARCHITECTURE.md), [ADR](docs/ADR_MVP.md) và [Assessment DDD](docs/ASSESSMENT_DDD.md).
- [Mẫu báo cáo có ERD theo database và Class Diagram RBAC](docs/REPORT_TEMPLATE.md).

## 6. Dịch vụ và tuyến API

| Dịch vụ | Cổng nội bộ | Dữ liệu sở hữu | Tuyến qua Gateway |
|---|---|---|---|
| Identity | 8084 | `identity_db` | `/ms/v1/identity/` |
| Content | 8085 | `content_db` | `/ms/v1/contents/` |
| Assessment | 8086 | `assessment_db` | `/ms/v1/attempts` |
| Interaction | 8083 | `interaction_db` | `/api/v1/interactions/` |
| Membership | 8082 | `membership_db` | `/api/v1/memberships/` |
| Vocabulary | 8087 | `vocabulary_db` | `/ms/v1/vocabulary/` |
| Chatbot | 8089 | `chatbot_db` với pgvector | `/ms/v1/chatbot/` |
| Gateway | 8088 | React và Expo web export | `/`, `/play/` và các tuyến API trên |
| RabbitMQ | 5672 | Queue sự kiện | Management trên cổng loopback riêng |

Các thao tác API dùng trong demo và smoke test.

| Thao tác | Phương thức và endpoint |
|---|---|
| Đăng ký / đăng nhập | `POST /ms/v1/identity/register`, `POST /ms/v1/identity/login` |
| Hồ sơ cá nhân | `GET /ms/v1/identity/me`, `PATCH /ms/v1/identity/me`, `POST /ms/v1/identity/me/password` |
| Xem quyền của phiên | `GET /ms/v1/identity/rbac/me`; giao diện giới hạn theo claims của JWT hiện tại |
| Danh sách và cấp vai trò | `GET /ms/v1/identity/admin/users?q=&role=ALL&page=0`, `POST /ms/v1/identity/admin/users/{id}/roles`; yêu cầu `rbac:manage` |
| Danh mục / chi tiết / tạo đề | `GET /ms/v1/contents/quizzes`, `GET /ms/v1/contents/quizzes/{id}`, `POST /ms/v1/contents/quizzes` |
| Bản nháp Teacher | `GET /ms/v1/contents/quizzes/mine`, `POST /ms/v1/contents/quizzes/drafts`, `GET/PUT /ms/v1/contents/quizzes/{id}/draft`, `POST /ms/v1/contents/quizzes/{id}/publish` |
| Kiểm duyệt đề | `GET /ms/v1/contents/quizzes/admin?q=&part=0&status=ALL&page=0`, `GET /ms/v1/contents/quizzes/admin/{id}`, `POST /ms/v1/contents/quizzes/admin/{id}/visibility`; yêu cầu `rbac:manage` |
| Mở bài / lịch sử | `POST /ms/v1/attempts`, `GET /ms/v1/attempts` |
| Lưu đáp án / nộp bài | `PUT /ms/v1/attempts/{id}/answers/{questionId}`, `POST /ms/v1/attempts/{id}/submit` |
| Xem gói / chuyển gói demo | `GET /api/v1/memberships/me`, `PUT /api/v1/memberships/me` |
| Lưu review / xem activity | `PUT /api/v1/interactions/contents/{id}/reviews/me`, `GET /api/v1/interactions/activities/me` |

Gateway chặn các tuyến nội bộ dành cho snapshot, entitlement, Listening và Chatbot, cùng health của Chatbot. [Cấu hình tuyến](gateway/nginx.conf). Danh mục công khai trả metadata, còn chi tiết công khai trả câu hỏi và lựa chọn. Đáp án được giữ ở snapshot nội bộ và Assessment chỉ trả kết quả cho chủ sở hữu. Content dùng một cờ hiển thị cho bản nháp và đề bị ẩn, đồng thời trả mã tác giả khi có. Cấu hình JWT HS256 dùng chung khóa và cơ chế tự chuyển PRO phục vụ demo cục bộ. Outbox chỉ đánh dấu `published=true` sau correlated publisher ACK từ RabbitMQ và khi không có mandatory return. NACK, NO_ROUTE, timeout hoặc lỗi kết nối giữ sự kiện ở trạng thái pending để retry. Broker ACK và cập nhật SQL là hai bước riêng, nên hệ thống dùng at-least-once delivery và consumer idempotency theo event ID.

Vocabulary dùng outbox riêng để phát `vocabulary.review.completed`. Interaction chống cộng XP lặp và chuyển sự kiện lỗi không requeue vào DLQ của luồng Gamification. [ADR-009](docs/ADR_MVP.md#adr-009--vocabulary-outbox-and-idempotent-xp).

## Chạy Trợ lý Chatbot TOEIC (M1 + M2)

`chatbot-service` (Python 3.14, FastAPI, SQLAlchemy async, Alembic, `pgvector`, Hybrid Dense + Okapi BM25 RRF) chạy trên cổng nội bộ `8089` và được định tuyến qua Nginx Gateway tại `/ms/v1/chatbot/`, giao diện React tại `/learner/chat`.

Chatbot là phần demo tùy chọn, xác nhận sau khi kiểm tra stack và chốt với Owner.

1. **Khởi động toàn bộ 16 container:**
   ```powershell
   docker compose up -d --build
   ```
   *(Mặc định `CHATBOT_LLM_MODE=auto`: tự động dùng Gemini thật khi có `GEMINI_API_KEY` trong `.env`, hoặc chuyển sang chế độ giả lập định sẵn khi chưa điền key; đặt `CHATBOT_LLM_MODE=gemini` để bắt buộc fail-closed nếu thiếu key).*
2. **Nạp kho mẹo làm bài TOEIC Part 1–7 (`PUBLISHED`) vào `chatbot-db`:**
   ```powershell
   docker compose exec chatbot-service uv run --no-sync python scripts/ingest_knowledge.py
   ```
   *(Lưu ý: Khi chuyển từ chế độ `fake` sang `GEMINI_API_KEY` thật, chạy lại lệnh trên với bản tăng `version` hoặc cập nhật lại vector để đồng bộ embedding của Gemini).*

   Với stack E2E cổng 18088, chỉ điền `GEMINI_API_KEY` trong `e2e.env` bên ngoài
   repo tại `%LOCALAPPDATA%\toeic-e2e` (Windows) hoặc `~/.toeic-e2e` (POSIX).
   Để trống hoặc bỏ biến này để dùng chế độ degraded với LLM và embedding giả lập.
   Xem lệnh rebuild, ingest và kiểm tra Gemini trong [hướng dẫn E2E](scripts/e2e/README.md#gemini-và-kho-mẹo-chatbot).
3. **Chạy kiểm thử Smoke E2E qua Gateway:**
   ```powershell
   python scripts/e2e/chatbot/chatbot_smoke.py
   ```
