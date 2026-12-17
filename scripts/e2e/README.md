# Đích E2E Listening Studio

Cần Python 3.9+, Docker đang chạy và Docker Compose v2. Chạy từ gốc repo.
Wrapper cố định project toeic-e2e, gateway tại http://127.0.0.1:18088
và RabbitMQ UI tại http://127.0.0.1:15673, đều trên loopback.

PowerShell:

    ./scripts/e2e/compose.ps1 init
    ./scripts/e2e/compose.ps1 --dry-run config
    ./scripts/e2e/compose.ps1 up -d
    ./scripts/e2e/compose.ps1 seed
    ./scripts/e2e/compose.ps1 stop

POSIX:

    sh scripts/e2e/compose.sh init
    sh scripts/e2e/compose.sh --dry-run config
    sh scripts/e2e/compose.sh up -d
    sh scripts/e2e/compose.sh seed
    sh scripts/e2e/compose.sh stop

Chỉ chạy init lần đầu. Trên Windows, e2e.env và accounts.json nằm trong
%LOCALAPPDATA%\toeic-e2e. Trên POSIX, chúng nằm trong ~/.toeic-e2e.
Giữ e2e.env cùng các volume đã khởi tạo. accounts.json tích lũy các tài khoản
qua từng lần seed. Dùng check-accounts để kiểm tra đăng nhập lại cho các tài khoản cũ và mới.
Riêng IMPORT_SYNTHETIC_REGISTRY_JSON luôn được lấy từ scripts/e2e/import/synthetic-registry.json
trong repo (giá trị cũ trong e2e.env nếu có sẽ bị bỏ qua, không cần sửa tay e2e.env).

Chỉ dùng wrapper để vận hành Compose cho E2E. Dùng stop để giữ dữ liệu.
Tuyệt đối tránh docker compose down -v. Lần up -d tiếp theo dùng lại volume.
start bật lại các container đã dừng với cấu hình Content an toàn.

### Gemini và kho mẹo Chatbot

Trên stack Full, thêm một dòng `GEMINI_API_KEY=` vào `e2e.env` bên ngoài repo
và điền khóa ngay sau dấu bằng. Khóa phải dài 20–256 ký tự, chỉ gồm chữ ASCII,
số, dấu chấm, gạch dưới và gạch ngang. Không dùng dấu nháy hoặc khoảng trắng.
Nhập khóa trực tiếp trong tệp
cục bộ. Giữ khóa ngoài chat, PR, ảnh chụp và log. Nếu biến vắng mặt hoặc rỗng,
Chatbot chạy degraded với LLM và embedding giả lập. Khi có khóa, Chatbot chạy
Gemini fail-closed. Lỗi từ Gemini sẽ trả thông báo tạm thời gián đoạn.

Chatbot mặc định dùng `gemini-3.1-flash-lite` cho cả phân loại ý định và sinh
câu trả lời. Để đổi model, thêm `GEMINI_CHAT_MODEL=<model-id>` vào `e2e.env`
bên ngoài repo rồi chạy `python scripts/e2e/compose.py refresh-chatbot`.
Model ID chỉ gồm chữ ASCII, số, dấu chấm, gạch dưới và gạch ngang.

Nếu kho mẹo trong `chatbot-db` đã được nạp bằng embedding giả, tăng trường
`version` trong front matter của các tài liệu Part 1–7 tại
`chatbot-service/knowledge/tips/` trước khi cập nhật. Ingest bỏ qua phiên bản
đã nạp có nội dung và trạng thái trùng khớp. Tăng phiên bản sẽ tạo vector mới
và archive bản đã xuất bản cũ. Thực hiện tương tự khi chuyển lại sang chế độ fake.

Khi gateway và `chatbot-db` đang chạy, kiểm tra cấu hình, rồi build và cập nhật
riêng Chatbot, đợi health check và ingest kho mẹo:

    ./scripts/e2e/compose.ps1 --dry-run config
    ./scripts/e2e/compose.ps1 refresh-chatbot

Trên POSIX dùng `sh scripts/e2e/compose.sh` với các đối số tương ứng.
`config` chỉ hiển thị chế độ dự kiến. Đọc bản tóm tắt ingest để kiểm tra
`embeddingModel` và số tệp đã nạp hoặc bỏ qua. Sau đó đăng nhập trên cổng
18088 và hỏi mẹo một Part, kiểm tra câu trả lời có trích dẫn từ kho mẹo.
Câu chào được xử lý nội bộ, nên hãy thử bằng câu hỏi về mẹo TOEIC để kiểm tra Gemini.
Chạy lại `refresh-chatbot` với cùng tài liệu giữ nguyên bản ghi đã nạp.

Gemini nhận câu hỏi, một phần lịch sử hội thoại và các đoạn mẹo được truy xuất
khi cần. Chỉ dùng câu hỏi thử nghiệm, tránh nhập thông tin cá nhân hoặc bí mật.

Full là mặc định. Thêm -Minimal trong PowerShell hoặc --minimal trên POSIX vào
trước lệnh để chạy Identity, Content và Interaction cùng ba DB, RabbitMQ và
gateway. Minimal chỉ cung cấp bằng chứng từng phần. up -d build lần lượt và chờ
HTTP cùng Flyway. RAM dưới 500 MiB chặn build mới. Nếu Docker báo hết đĩa,
dừng phiên build và báo Orchestrator.

Các thao tác phục vụ smoke:

- Trên stack Full đã chạy, dùng `python tests/listening_runtime_smoke.py --local`
  (POSIX dùng `python3`). Có thể chỉ định
  `--base-url http://127.0.0.1:18088 --summary-path <tệp-kết-quả>`.
  Smoke kiểm tra cờ YouTube thật trong Content, tự khôi phục Listening nếu R15
  dở dang, và bật lại Listening sau hai phép kiểm chạy với cờ tắt (R15, R30).
  Dùng `--local --failure-logs` để lấy log đã che bí mật.
- config trả projection đã lọc. --dry-run config còn xác thực container hiện có.
- ps và logs <service> xem trạng thái và log đã che bí mật.
- content-flags lấy trạng thái Listening và YouTube từ Content đang chạy.
- flyway <db-service> đọc lịch sử migration. probe-media kiểm UID và quyền ghi.
- media-space <reserved-bytes> <next-file-bytes> kiểm usable bytes tại mount,
  cộng dung lượng đặt chỗ và tệp kế tiếp vào ngưỡng 5 GiB.
- recreate-content disable phục vụ R15. recreate-content restore bật lại
  Listening và xác minh trạng thái an toàn.
- Chỉ phiên T2 sử dụng -YoutubeCheckpoint recreate-content (POSIX:
  --youtube-checkpoint recreate-content). Thiết lập cờ YouTube và khóa bằng
  môi trường phiên chạy. Wrapper giữ khóa trong checkpoint. Nhấn Enter để thu hồi,
  tạo lại Content và xác minh cờ đã tắt cùng khóa rỗng. Nếu phiên bị kill,
  chạy up -d hoặc recreate-content restore trước smoke.

Vite vẫn dùng cổng 8088 mặc định. Chạy từ frontend/ khi cần proxy vào E2E.

PowerShell:

    $env:VITE_PROXY_TARGET='http://127.0.0.1:18088'; npm run dev

POSIX:

    VITE_PROXY_TARGET=http://127.0.0.1:18088 npm run dev

Kiểm tra wrapper không cần Docker:

    python -m unittest discover -s scripts/e2e -v
