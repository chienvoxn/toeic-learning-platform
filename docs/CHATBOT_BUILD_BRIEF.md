# Build brief — Chatbot MVP (M1 + M2), giao cho agent triển khai

| Thuộc tính | Giá trị |
|---|---|
| Phiên bản | 0.1 — 17/12/2026 |
| Baseline | `develop-micro` @ `2cdbc03` (agent ghi lại SHA thực tế khi bắt đầu từng task) |
| Người duyệt | Owner |
| Mục tiêu | Một tính năng chatbot **chạy được end-to-end bằng `docker compose up`** và **tích hợp vào frontend React** |

## 1. Đọc gì, theo thứ tự nào

1. `AGENTS.md` và các file trong `.agents/` theo routing (bắt buộc, áp dụng cho mọi task).
2. **[CHATBOT_MVP_SPEC.md](CHATBOT_MVP_SPEC.md): spec để build.** Mọi API, schema, thuật toán và tiêu chí nghiệm thu lấy từ đây.
3. [CHATBOT_BUSINESS_FLOW.md](CHATBOT_BUSINESS_FLOW.md): chỉ là tài liệu nền. Chỉ đọc khi spec MVP nói "giữ theo tài liệu cha".

**Thứ tự ưu tiên khi mâu thuẫn:** chỉ thị trực tiếp của Owner > `AGENTS.md` > brief này > `CHATBOT_MVP_SPEC.md` > `CHATBOT_BUSINESS_FLOW.md`.

Gặp chỗ spec không nói rõ thì **dừng và hỏi Owner**, không tự đoán ý.

## 2. Quyết định đã chốt cho lần build này

| ID | Giá trị áp dụng |
|---|---|
| Stack | Python 3.14, uv, FastAPI, langchain-core + langchain-google-genai (không dùng LangGraph), SQLAlchemy async, Alembic, pgvector |
| Tìm kiếm | Hybrid: dense (pgvector) + BM25 trong bộ nhớ, gộp RRF, top 4, chưa rerank (spec 7.3) |
| D-M1 | **Owner đã chốt (17/12/2026):** Gemini cho cả chat và embedding. Tên model đặt trong biến môi trường; agent đề xuất sau T1b, Owner chốt. **Owner sẽ thêm `GEMINI_API_KEY` sau**, nên mọi task trừ T1b phải làm được khi chưa có key (xem mục 5) |
| D-M2 | **Owner đã chốt (17/12/2026):** kho kiến thức thuộc chatbot (`chatbot-service/knowledge/`) |
| D-M3 | **Owner đã chốt (17/12/2026):** mọi tài khoản đăng nhập (LEARNER, TEACHER, ADMIN) đều dùng được chatbot; **không giới hạn lượt chat** (không quota ngày, không phân biệt FREE/PRO, không gọi membership-service). Vẫn giữ rate limit ngắn hạn chống lạm dụng theo spec 9.2 |
| D-M4 | **Owner đã chốt (17/12/2026):** xóa mềm ngay khi người dùng xóa; xóa hẳn sau 30 ngày bằng job nền **trong MVP** (spec 9.5) |
| D-M5 | **Owner đã chốt (17/12/2026):** tra từ chỉ dành cho học viên (LEARNER), giữ nguyên quyền của vocabulary-service. TEACHER/ADMIN nhận cảnh báo `LEARNER_ONLY` |

## 3. Thông tin tích hợp (source-verified tại `2cdbc03`)

| Mục | Giá trị |
|---|---|
| Port nội bộ đang dùng | identity 8084, content 8085, assessment 8086, membership 8082, interaction 8083, vocabulary 8087, gateway 8088 |
| Port cho chatbot-service | **8089** (chỉ trong mạng Compose, không publish ra host) |
| Base URL nội bộ | `http://vocabulary-service:8087`, `http://content-service:8085` (MVP không gọi membership-service) |
| Cách Gateway định tuyến | `set $backend "http://<service>:<port>"; proxy_pass $backend;` trong `gateway/nginx.conf` |
| Biến môi trường dùng chung | Anchor `x-app-env` trong `docker-compose.yml` (`JWT_SECRET`, `DB_PASSWORD`…). Không dùng `JAVA_TOOL_OPTIONS` cho service Python; khai báo riêng các biến cần thiết |
| Volume | Thêm `chatbot_data` vào khối `volumes:` |
| Frontend | Router ở `frontend/src/app/router.tsx`; nhóm route `/learner` có sẵn (dashboard, vocabulary, listening…). Thêm `/learner/chat` và mục điều hướng trong layout learner |
| Bí mật | `.env` đã nằm trong `.gitignore`. **Agent không đọc, không in và không sửa `.env`.** Chỉ thêm khóa mẫu vào `.env.example` (`GEMINI_API_KEY=` để trống); Owner tự điền `GEMINI_API_KEY` vào `.env` khi có key. Trong compose dùng `${GEMINI_API_KEY:-}`, **không dùng `:?`**, để thiếu key không làm hỏng `docker compose up` của các service khác |
| File chưa được track | `docker-compose.override.yml` là cấu hình local của Owner: không sửa, không commit |

## 4. Phạm vi file được phép thay đổi

| Nhóm | File | Task |
|---|---|---|
| Luật agent | `AGENTS.md`, `.agents/rules/backend.md` (thêm mục Python) | T0 |
| Service mới | Toàn bộ `chatbot-service/**` | T1–T3, T6–T9 |
| Hạ tầng | `docker-compose.yml`, `gateway/nginx.conf`, `.env.example`, `.github/workflows/microservices-ci.yml` | T4 |
| Frontend | `frontend/src/api/chatbot.ts`, `frontend/src/pages/learner/ChatPage.tsx`, `frontend/src/features/chat/**`, `frontend/src/app/router.tsx`, layout/nav của learner, test tương ứng | T5 |
| Smoke | `scripts/e2e/chatbot/chatbot_smoke.py` | T4/T9 |
| Tài liệu | `docs/CHATBOT_*.md`, `README.md` (mục chạy chatbot) | Mọi task |

**Không được sửa:** source, migration hay API của 6 service Java; route và khối rate limit đang có của Gateway (chỉ được thêm khối mới); `.env`; `docker-compose.override.yml`. Cần đổi gì ngoài phạm vi trên thì phải hỏi Owner.

## 5. Thứ tự task và cổng kiểm tra

Mỗi task phải ghi rõ: agent phụ trách, baseline SHA, file thay đổi, quality gate, mức bằng chứng (source / test / runtime-verified).

| Task | Kết quả | Gate bắt buộc trước khi sang task kế tiếp |
|---|---|---|
| T0 | Luật Python trong AGENTS.md và `.agents/` | Owner duyệt nội dung |
| T1a | PoC dependency: `uv.lock` tái lập được trên Python 3.14 (không cần key) | Báo cáo dependency: không có `langgraph`; tracing đã tắt |
| T1b | PoC Gemini: gọi chat 1 lần và embed 1 lần với key thật | **Chỉ làm khi Owner báo đã thêm key.** Có số chiều embedding, độ trễ và model đề xuất; Owner chốt tên model. T2–T5 không phải chờ bước này (dùng LLM giả) |
| T2 | JWT, DB, API hội thoại | `ruff`, `mypy --strict`, `pytest` unit + integration đều xanh |
| T3 | Lượt chat M1 | AT M1-01 → M1-08 pass; test đồng thời, lease và idempotency pass |
| T4 | Dockerfile, Compose, Gateway, CI, smoke M1 | `docker compose up -d --build` chạy đủ **16 container healthy**; Gateway trả 404 cho `/ms/v1/chatbot/health` và path `/internal/`; smoke M1 pass |
| T5 | UI chat trên web (mục 5.1) | `npm run lint`, `npm run typecheck`, `npm run test`, `npm run build` pass; kiểm tay ở 320px, 768px, 1280px qua Gateway; đủ các tiêu chí UI-01 → UI-12 |
| T6 | Tra từ | AT M2-01 → M2-03 |
| T7 | Kho mẹo + BM25 + RAG | Test RAG/BM25 pass; **7 file mẹo do agent soạn để ở `status: DRAFT`**; Owner hoặc người có chuyên môn duyệt rồi mới chuyển `PUBLISHED` và chạy ingest |
| T8 | Gợi ý đề | AT M2-06 |
| T9 | Bộ đánh giá và smoke M2 | Báo cáo mục 10.3 của spec; smoke M2 pass |

### 5.1. Yêu cầu giao diện web (T5)

**Nền tảng:** chỉ làm trên **web**, cụ thể là frontend React `frontend/` (React 18, TypeScript, Vite, Tailwind, Radix UI, lucide-react, `@tanstack/react-query`). **Không** làm cho giao diện cũ `web/` và không làm app mobile. API backend là REST/JSON nên client khác có thể dùng lại sau này.

**Bắt buộc đọc** `.agents/skills/toeic-ui-ux/SKILL.md` và `.agents/rules/frontend.md`. Dùng component, màu và token sẵn có của Design System; không tạo hệ thống style riêng cho chatbot.

**Bố cục**
- Route `/learner/chat`, nằm trong layout learner có sẵn, cộng thêm một mục "Trợ lý TOEIC" trên thanh điều hướng.
- **Desktop (≥ 1024px):** hai cột. Bên trái là danh sách hội thoại (tạo mới, chọn, xóa); bên phải là khung chat.
- **Tablet và điện thoại (< 1024px):** một cột. Danh sách hội thoại mở bằng drawer (Radix Dialog/Sheet).
- Ô nhập tin cố định ở cuối khung chat:
  - Enter để gửi; Shift+Enter để xuống dòng.
  - Có bộ đếm ký tự, tối đa 1.000.
  - Khóa nút gửi khi đang chờ trả lời.
  - Trên điện thoại, bàn phím ảo không được che ô nhập.
- Màn hình hội thoại mới hiện lời chào và 3–4 câu hỏi gợi ý dạng chip, chỉ gợi ý tính năng đang bật (ví dụ "considerable nghĩa là gì?", "Mẹo làm Part 5", "Có đề Part 3 nào?").

**Hiển thị câu trả lời**
- Tin của người dùng và của bot có kiểu khác nhau, kèm thời gian gửi. Tự cuộn xuống tin mới nhất, trừ khi người dùng đang cuộn lên đọc tin cũ.
- **Hiển thị Markdown an toàn.** Không có thư viện Markdown nào trong `frontend/package.json` tại `2cdbc03`, nên phải chọn một trong hai cách:
  - (a) tự hiển thị một tập con (in đậm, in nghiêng, danh sách, đoạn văn, mã inline) bằng phần tử React, **không dùng `dangerouslySetInnerHTML`**;
  - (b) thêm `react-markdown`, bật `skipHtml`, chỉ cho phép một danh sách phần tử cố định.

  Chọn (b) thì phải ghi dependency mới vào báo cáo task.
- Liên kết: chỉ hiển thị liên kết nội bộ của app thành `<Link>`. Liên kết ngoài hiển thị dạng text, hoặc nếu cho bấm thì phải có `rel="noopener noreferrer" target="_blank"`.
- **Nguồn (`sources`):**
  - Hiển thị dưới mỗi câu trả lời dạng chip theo loại: Từ vựng / Mẹo / Đề luyện.
  - Chip Từ vựng dẫn tới `/learner/vocabulary/decks/:deckId`. Chip Đề luyện dẫn tới trang đề tương ứng đang có trong router.
  - Không tự dựng URL từ dữ liệu khác ngoài `refId`.
- **Trạng thái của câu trả lời:**
  - `REFUSED` và `CLARIFICATION_REQUIRED` dùng kiểu thông báo trung tính.
  - `PARTIAL` hiển thị thêm cảnh báo.
  - Mỗi giá trị trong `warnings` có một câu tiếng Việt thân thiện, ví dụ `LEARNER_ONLY`: "Tra từ trong kho hiện chỉ dành cho tài khoản học viên".
- **Không hiển thị bộ đếm lượt hay thanh hạn mức**, vì chatbot không giới hạn lượt chat (D-M3).

**Trạng thái và lỗi (theo 4 trạng thái của `toeic-ui-ux`)**

| Tình huống | Hiển thị |
|---|---|
| Đang tải danh sách hoặc lịch sử | Skeleton |
| Đang chờ bot trả lời | Bong bóng "đang soạn…" (typing indicator); không cho gửi tin khác trong cùng hội thoại |
| Chưa có hội thoại | Empty state kèm nút "Bắt đầu trò chuyện" |
| 401 | Chuyển về đăng nhập theo cơ chế sẵn có của app |
| 404 | "Hội thoại không tồn tại hoặc đã bị xóa"; quay về danh sách |
| 409 `TURN_IN_PROGRESS` | "Câu trước đang được xử lý, vui lòng đợi" |
| 429 `RATE_LIMITED` | "Bạn đang gửi quá nhanh, vui lòng thử lại sau N giây" (N lấy từ header `Retry-After`); nút Thử lại chỉ bật khi hết thời gian chờ |
| 503, 504, lỗi mạng | Thông báo kèm nút **Thử lại** |
| Chatbot chưa sẵn sàng (chưa có key Gemini, service unhealthy, Gateway trả 502/503) | "Trợ lý đang tạm ngưng, vui lòng quay lại sau"; các trang khác của app vẫn dùng bình thường |

**Gửi lại an toàn (idempotency)**
- Mỗi tin gửi đi tạo `clientMessageId` bằng `crypto.randomUUID()` **một lần**. Nút Thử lại dùng lại đúng ID đó để server không tính hai lần.
- Tin gửi lỗi vẫn hiện trong khung chat (có đánh dấu lỗi), không làm mất nội dung đã gõ.

**Khả năng tiếp cận (accessibility)**
- Danh sách tin nhắn có `role="log"` và `aria-live="polite"`.
- Nút chỉ có icon phải có `aria-label`.
- Thao tác được hoàn toàn bằng bàn phím; focus quay lại ô nhập sau khi gửi.
- Độ tương phản đạt WCAG AA.
- Tôn trọng `prefers-reduced-motion` cho hiệu ứng typing.

**Tiêu chí nghiệm thu giao diện**

| ID | Kiểm tra |
|---|---|
| UI-01 | Ở 320px, 768px và 1280px không bị tràn ngang; ô nhập luôn nhìn thấy |
| UI-02 | Tạo, chọn và xóa hội thoại; sau khi xóa, hội thoại biến mất khỏi danh sách |
| UI-03 | Gửi "xin chào" thì nhận trả lời; không có bộ đếm lượt nào trên giao diện |
| UI-04 | Câu trả lời tra từ có chip nguồn dẫn đúng tới deck |
| UI-05 | Câu trả lời chứa `<script>` hoặc `<img onerror>` hiển thị như text, không thực thi |
| UI-06 | 429 `RATE_LIMITED` hiện đúng số giây chờ theo `Retry-After`; 502/503 hiện "Trợ lý đang tạm ngưng" |
| UI-07 | Mất mạng khi gửi thì hiện tin lỗi; bấm Thử lại gửi cùng `clientMessageId` (kiểm bằng test giả lập fetch) |
| UI-08 | Trong lúc chờ trả lời không gửi được tin thứ hai |
| UI-09 | Đi qua hết các thao tác chỉ bằng bàn phím được |
| UI-10 | Chip gợi ý chỉ hiện tính năng đang bật |
| UI-11 | Lịch sử tải lại đúng sau khi refresh trang |
| UI-12 | Không có lỗi trong console; không lưu nội dung chat vào `localStorage` |

**Test frontend (Vitest)** phải bao gồm: API client (`frontend/src/api/chatbot.ts`) với từng mã lỗi; gửi lại cùng ID; hiển thị Markdown an toàn (UI-05); ánh xạ `warnings` sang thông báo; và các trạng thái loading, empty, error.

## 6. Định nghĩa "chạy được và đã tích hợp" (Definition of Done)

1. Từ một repo sạch, có `.env` đầy đủ: `docker compose up -d --build` thì toàn bộ 16 container healthy; `alembic upgrade head` tự chạy khi chatbot khởi động.
2. Chạy `uv run python scripts/ingest_knowledge.py` (trong container chatbot) để nạp mẹo thi, ngữ pháp và từ vựng từ ba thư mục trong `knowledge/`.
3. Mở frontend, đăng nhập bằng tài khoản learner demo, vào **/learner/chat**, rồi kiểm:
   - chào hỏi;
   - hỏi "bạn làm được gì";
   - tra một từ có trong deck đã publish;
   - hỏi mẹo Part 5;
   - hỏi đề Part 3;
   - dán câu A/B/C/D và hỏi đáp án (phải bị từ chối);
   - xem lại lịch sử, rồi xóa hội thoại.
4. `scripts/e2e/chatbot/chatbot_smoke.py` (viết theo mẫu `scripts/e2e/import/e2e_import_smoke.py`, mật khẩu lấy từ tham số hoặc biến môi trường, không in token) kiểm qua Gateway:
   - 401 khi không có token;
   - tạo hội thoại;
   - lời chào được trả lời mà không gọi LLM;
   - tra từ có nguồn `VOCABULARY`;
   - câu hỏi mẹo có nguồn `KNOWLEDGE` hoặc trả lời "chưa có mẹo" khi kho rỗng;
   - câu giải đề trả `REFUSED`;
   - đọc hội thoại của người khác trả 404;
   - xóa hội thoại trả 204.
5. Tắt `CHATBOT_FEATURE_*` thì các intent M2 trả lời "tính năng sắp có" mà không lỗi.
6. Không có service Java nào bị sửa; regression hiện có (CI Java và frontend) vẫn xanh.
7. Thiếu `GEMINI_API_KEY` thì chatbot không khởi động và báo lỗi cấu hình rõ ràng (không in giá trị bí mật); `docker compose up` vẫn chạy được 15 container còn lại; frontend hiện "Trợ lý đang tạm ngưng".
8. Xóa hội thoại thì biến mất ngay; job xóa hẳn chạy được và chỉ xóa hội thoại đã xóa mềm quá 30 ngày (có test với clock giả).
9. Các bước 1–4 cần trả lời từ Gemini chỉ kiểm được sau khi Owner thêm key. Trước đó, agent chứng minh luồng bằng test tự động với LLM giả và ghi rõ phần nào **chưa** runtime-verified.

## 7. Quy tắc làm việc

- **Không commit, push hay merge** khi Owner chưa cho phép rõ ràng. Không dùng `git add .`. Không tạo hay chuyển branch khi chưa được yêu cầu.
- **Không chạy `docker compose down -v`**, không xóa volume.
- **Không cài phần mềm toàn cục** ngoài dependency khai báo trong `pyproject.toml` hoặc `package.json` của task. Thêm dependency mới thì phải liệt kê trong báo cáo.
- **Không gửi dữ liệu thật của người dùng tới Gemini khi chạy test tự động.** Test unit và integration dùng LLM giả; chỉ `tests/eval` gọi Gemini thật, và phải chạy thủ công.
- **Báo cáo mỗi task:** file thay đổi · lệnh test và kết quả · lỗi còn lại · rủi ro · SHA và thời điểm.
- Review chéo phải so trực tiếp `git diff` và source, không tin báo cáo của agent kia.
