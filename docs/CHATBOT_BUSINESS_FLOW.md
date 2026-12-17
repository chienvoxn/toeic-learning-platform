# Đặc tả nghiệp vụ và luồng xử lý TOEIC AI Chatbot

| Thuộc tính | Giá trị |
|---|---|
| Phiên bản | 0.2 — 04/12/2026 |
| Trạng thái | DRAFT / PROPOSED — chờ Owner duyệt |
| Baseline khảo sát | `develop-micro` — `f24006fe179f6f682234d1821cf3a1a75b415752` |
| Phụ trách tài liệu | Codex |
| Phạm vi | Đặc tả nghiệp vụ, tích hợp, đánh giá và kế hoạch triển khai chatbot |

Các API hiện hữu trong mục 4 được đối chiếu với source tại baseline (source-verified). Hành vi chatbot, contract mới, thiết kế lưu trữ và ngưỡng đánh giá là đề xuất. Người dùng đã xác nhận Python 3.14 và LangChain là framework AI duy nhất; không sử dụng LangGraph hoặc dịch vụ LangSmith. Các thành phần còn lại cần kiểm chứng tương thích và duyệt trước khi triển khai. Chưa có bằng chứng test-verified hoặc runtime-verified cho chatbot.

## 1. Mục tiêu nghiệp vụ

Chatbot đóng vai trò trợ giảng TOEIC trong nền tảng học tập. Người dùng đặt câu hỏi bằng tiếng Việt hoặc tiếng Anh, nhận lời giải thích dễ hiểu, ví dụ tiếng Anh và nguồn tham chiếu khi có. Hệ thống khai thác dữ liệu học tập đang tồn tại thông qua API của service sở hữu dữ liệu, kết hợp kho kiến thức đã duyệt và mô hình ngôn ngữ.

| ID | Yêu cầu | Ưu tiên |
|---|---|---|
| BR-01 | Đăng nhập, tạo hội thoại, hỏi đáp nhiều lượt, xem/xóa lịch sử của chính mình | P0 |
| BR-02 | Tra từ vựng từ Vocabulary Service trước khi dùng kiến thức bổ sung | P0 |
| BR-03 | Giải thích ngữ pháp, Reading, Listening dựa trên tài liệu hợp lệ | P0 |
| BR-04 | Giải thích câu hỏi trong bài làm đã chấm, dựa trên snapshot của bài làm | P0 |
| BR-05 | Kiểm tra quyền, bảo vệ dữ liệu cá nhân và chặn hỗ trợ học thuật trong lượt thi đang diễn ra | P0 |
| BR-06 | Quản lý giới hạn lượt chat, lỗi, retry, thời gian và chi phí | P0 |
| BR-07 | Đánh giá định lượng chất lượng câu trả lời, truy xuất, bảo mật và hiệu năng | P0 |
| BR-08 | Nhận xét tiến độ cá nhân, gợi ý học tập từ dữ liệu thực | P1 |
| BR-09 | Quản trị kho kiến thức, phản hồi câu trả lời và streaming | P1 |

### 1.1. Tác nhân và phạm vi quyền

| Tác nhân | Hành vi |
|---|---|
| Guest | Yêu cầu đăng nhập trước khi gửi câu hỏi hoặc đọc hội thoại |
| Learner | Tra cứu, học và xem dữ liệu của chính mình |
| Teacher / Admin | Hỏi đáp và đọc dữ liệu học tập thuộc chính mình nếu có quyền hiện hành |
| Admin quản trị tri thức | Quản lý tài liệu qua quyền đề xuất `chatbot:knowledge:manage` (P1) |

Chatbot chỉ có công cụ nghiệp vụ đọc. Không tự nộp bài, sửa đáp án, chấm điểm, cập nhật flashcard, đổi gói hội viên hoặc đọc dữ liệu riêng của người khác. Quyền quản trị tri thức không cấp quyền đọc hội thoại hay bài làm của học viên.

## 2. Kiến trúc đề xuất

```mermaid
flowchart LR
    UI[React / web] --> GW[Nginx Gateway]
    GW --> API[FastAPI Chatbot Service]
    API --> GUARD[JWT / Policy / Quota]
    GUARD --> FLOW[Python application service + LangChain]
    FLOW --> LLM[Gemini LLM]
    FLOW --> TOOLS[HTTPX read-only tools]
    TOOLS --> VOC[Vocabulary]
    TOOLS --> ASM[Assessment]
    TOOLS --> CT[Content]
    TOOLS --> IT[Interaction]
    TOOLS --> MEM[Membership]
    TOOLS --> ID[Identity]
    FLOW --> RAG[Knowledge retrieval]
    RAG --> DB[(Chatbot PostgreSQL + pgvector)]
    API --> DB
```

Baseline gồm 6 service Java, 6 PostgreSQL, RabbitMQ và Gateway (14 container trong Compose). Chatbot là bounded context thứ 7, sở hữu database hội thoại và tri thức riêng; nếu thêm đúng một service và một database thì dự kiến 16 container. Các service cũ tiếp tục sở hữu dữ liệu nghiệp vụ. Dùng UUID để tham chiếu liên service, không JOIN hoặc FK sang database khác. Gateway là entrypoint công khai duy nhất. MVP chưa cần consumer RabbitMQ mới hay thay đổi sự kiện AttemptGraded.

## 3. Công nghệ và cấu trúc triển khai

| Thành phần | Đề xuất |
|---|---|
| Runtime | Python 3.14.x; `requires-python = ">=3.14,<3.15"`; `.python-version` 3.14 |
| API | FastAPI, Uvicorn, Pydantic |
| Điều phối AI | LangChain Core (`langchain-core`), `ChatPromptTemplate`, `bind_tools`, `with_structured_output`; application service Python điều phối các bước và giới hạn vòng tool |
| LLM / embedding | Gemini qua `langchain-google-genai`; model và embedding version cố định sau PoC |
| Dữ liệu | PostgreSQL 17, pgvector, SQLAlchemy, Alembic |
| Tích hợp | HTTPX, PyJWT, JWT hiện hữu của Identity |
| Dependency / deploy | uv, uv.lock, `python:3.14-slim`, Docker Compose |
| Kiểm thử | Pytest, k6, rubric đánh giá thủ công; RAGAS tùy chọn trong evaluator độc lập, kiểm tra dependency trước khi chọn |

Kiểm chứng toàn bộ dependency và Docker image trên Python 3.14 trước khi khóa version. Nếu công cụ đánh giá chưa tương thích, đề xuất chạy evaluator độc lập sau khi được duyệt; runtime chatbot vẫn là Python 3.14. Không cần Redis/Celery cho MVP nếu PostgreSQL đáp ứng quota, lịch sử và concurrency.

**Quyết định về framework AI:** dùng trực tiếp các thành phần LangChain Core và package tích hợp Gemini. Application service Python kiểm soát vòng lặp tool calling và các nhánh nghiệp vụ; không dùng `create_agent` của LangChain v1 vì cơ chế agent này dựa trên LangGraph. Package `langchain` v1 hiện khai báo LangGraph là dependency; ưu tiên cài `langchain-core` và package tích hợp cần thiết để tránh phụ thuộc đó. `langchain-core` hiện khai báo SDK `langsmith` là dependency bắc cầu bắt buộc: nếu xuất hiện trong lockfile thì chỉ giữ theo yêu cầu của thư viện, không sử dụng API LangSmith, không cấu hình API key và tắt tracing (`LANGSMITH_TRACING=false`). Kiểm tra dependency tree và cấu hình khi PoC; nếu yêu cầu cấm cả SDK bắc cầu, cần chốt lại tính khả thi trước khi triển khai.

Tham chiếu dependency upstream: [LangChain v1](https://github.com/langchain-ai/langchain/blob/master/libs/langchain_v1/pyproject.toml), [LangChain Core](https://github.com/langchain-ai/langchain/blob/master/libs/core/pyproject.toml). Version thực tế sẽ được khóa trong PoC.

```text
chatbot-service/
  pyproject.toml, uv.lock, Dockerfile
  app/
    main.py
    entrypoints/          # HTTP, schema request/response
    core/                 # domain, application, ports, policy
    adapters/             # LLM, HTTP clients, retrieval, JWT
    data/                 # persistence, repositories
  migrations/
  tests/
  evaluation/             # golden dataset, rubric, reports
```
## 4. Tích hợp dữ liệu hiện có và khoảng trống

| Nguồn | API đã có (source-verified) | Cách chatbot sử dụng |
|---|---|---|
| Identity | `GET /ms/v1/identity/me`, `/ms/v1/identity/rbac/me` | Xác thực và đối chiếu quyền theo actor |
| Vocabulary | `GET /ms/v1/vocabulary/decks`, `/decks/{deckId}`, `/progress/me`, `/reviews/queue`, `/reviews/history` (các path rút gọn cùng prefix) | Tra bộ thẻ, từ và tiến độ cá nhân |
| Assessment | `GET /ms/v1/attempts`, `/ms/v1/attempts/{id}` | Đọc bài làm của chính mình, chỉ giải đáp từ snapshot GRADED |
| Content | `GET /ms/v1/contents/quizzes`, `/ms/v1/contents/quizzes/{id}` | Danh mục đề công khai, không có đáp án |
| Listening / Content | `GET /ms/v1/contents/listening/lessons`, `/lessons/{id}`, `/lessons/{id}/transcript` (cùng prefix) | Bài học và transcript mà actor có quyền đọc |
| Interaction | `GET /api/v1/interactions/activities/me`, `/api/v1/interactions/listening/progress/me`, `/api/v1/interactions/listening/exercises/attempts`, `/api/v1/interactions/listening/exercises/attempts/{attemptId}`, `/api/v1/interactions/listening/exercises/stats/me` | Tiến độ, lịch sử luyện nghe; cần kiểm tra DTO chi tiết trước khi dùng để giải bài |
| Membership | `GET /api/v1/memberships/me` | Lấy planCode FREE/PRO và trạng thái gói; quota chat riêng |

| GAP | Hiện trạng | Thay đổi đề xuất |
|---|---|---|
| GAP-01 | Vocabulary có danh sách deck/card nhưng chưa có API tìm trực tiếp theo từ | `GET /ms/v1/vocabulary/words?query=considerable&limit=5`; tìm exact không phân biệt hoa thường, sau đó prefix; `200 []` nếu không có; trả card/deck ID, word, IPA, loại từ, nghĩa, ví dụ, TOEIC tip. PoC có thể đọc deck đã biết với giới hạn rõ ràng. |
| GAP-02 | Assessment trả danh sách bài làm dạng view đầy đủ | API tóm tắt/phân trang và trạng thái active để giảm dữ liệu thừa |
| GAP-03 | Question trong AttemptView chưa có Part | Chỉ phân tích Part khi có mapping hợp lệ; không tự suy từ vị trí câu; không tự quy đổi điểm 5–990 |
| GAP-04 | Membership có `maxPracticePerDay` dùng cho lượt luyện đề | Định nghĩa chính sách quota chatbot riêng cho FREE/PRO |
| GAP-05 | Chưa có kho tri thức chatbot | Database riêng, tài liệu có phiên bản, nguồn, license, trạng thái duyệt và embedding |
| GAP-06 | Assessment chỉ có IN_PROGRESS/GRADED, chưa có expiry; Listening exercise có IN_PROGRESS/SUBMITTED/EXPIRED | Thống nhất lifecycle bỏ dở và hợp đồng tra active status đáng tin cậy; fail closed nếu trạng thái không xác định |

Gateway hiện chặn các route nội bộ của quizzes, memberships và listening. Chatbot dùng bearer token của actor trên API đọc đã được cấp quyền. Không cấp X-Service-Key để lấy quiz snapshot nội bộ hoặc truy cập database service khác. Dữ liệu từ Activity có thể cập nhật chậm qua AttemptGraded, nên trạng thái chấm bài lấy trực tiếp từ Assessment.

### 4.1. Bằng chứng source

Các đường dẫn dưới đây tương đối với root repo; mỗi service sử dụng `src/main/java/com/toeic/<context>/` làm package root.

- `AGENTS.md`, `docker-compose.yml`, `gateway/nginx.conf` — ranh giới service, topology và route.
- Vocabulary: `entrypoints/VocabularyController.java`, `core/VocabularyViews.java`, `src/main/resources/db/migration/V1__vocabulary_schema.sql` (trong vocabulary-service).
- Assessment: `entrypoints/AttemptController.java`, `core/AttemptApplicationService.java`, `core/AttemptView.java`, `core/AttemptStatus.java`.
- Content: `entrypoints/QuizController.java`, `listening/core/LessonService.java` — published quiz và kiểm tra quyền đọc bài nghe.
- Identity: `adapters/security/TokenService.java` — contract JWT.
- Membership: `entrypoints/MembershipController.java`; Interaction: `entrypoints/ActivityController.java` và các controller/repository listening — quyền và trạng thái.

## 5. Luồng nghiệp vụ tổng quát

```mermaid
flowchart TD
    A[Người dùng gửi câu hỏi] --> B[JWT, ownership, validate input]
    B --> C{Quyền, gói và trạng thái thi hợp lệ?}
    C -- Không --> X[Từ chối hoặc hướng dẫn]
    C -- Có --> D[Reserve quota và chat turn]
    D --> E[Đọc lịch sử đã lọc quyền]
    E --> F{Phân loại intent}
    F -- Dữ liệu hệ thống --> G[Tool calling qua API đọc]
    F -- Kiến thức --> H[RAG tài liệu được duyệt]
    F -- Kết hợp --> I[Tool + RAG]
    F -- Thiếu ngữ cảnh --> J[Hỏi lại]
    G --> K[Lọc evidence và tạo câu trả lời]
    H --> K
    I --> K
    K --> L[Kiểm tra nguồn, output, quyền và trạng thái thi]
    J --> L
    L --> M[Chốt lượt và lưu kết quả]
    M --> N[Trả response cho UI]
```

Thứ tự ưu tiên nguồn: API nghiệp vụ chính chủ → tài liệu RAG đã duyệt → kiến thức chung có nhãn bổ sung nếu chính sách cho phép. LLM không được quyết định quyền truy cập. Intent chỉ chọn hành vi trong allowlist; server kiểm tra schema đối số, endpoint cố định, actor từ JWT và phạm vi dữ liệu trước mỗi lần gọi. Thiếu dữ liệu thì thông báo thiếu hoặc hỏi lại. Lỗi service cần phân biệt với kết quả tra cứu rỗng.

Application service Python điều phối các bước `validate_context`, `load_memory`, `route_intent`, `call_tools`, `retrieve_knowledge`, `generate_answer`, `validate_answer`, `persist_turn`. Dùng LangChain prompt, model và structured output để phân loại intent và sinh câu trả lời. Khi cần dữ liệu hệ thống, gọi model với `bind_tools`, đọc tool calls, kiểm tra quyền và đối số, chạy tool được phép, đưa `ToolMessage` vào lượt tiếp theo rồi sinh câu trả lời. Vòng lặp có giới hạn và deadline; RAG gọi retriever trực tiếp, lịch sử và trạng thái lượt được quản lý trong PostgreSQL. Bước guard chạy trước tool/retrieval và trước khi phát output; context từ UI chỉ là gợi ý.

## 6. Luồng nghiệp vụ chi tiết

### UC-01 — Tra từ vựng (BR-02, P0)

Ví dụ: người dùng hỏi "considerable nghĩa là gì?".

```mermaid
sequenceDiagram
    actor U as Learner
    participant C as Chatbot
    participant L as LangChain
    participant V as Vocabulary Service
    participant D as Vocabulary DB
    U->>C: considerable nghĩa là gì?
    C->>C: JWT, quota, exam guard
    C->>L: Chọn intent và tool
    L->>C: lookup_word(considerable)
    C->>V: GET words?query=considerable (API đề xuất)
    V->>D: Tra flashcards theo từ
    D-->>V: Card khớp
    V-->>C: DTO từ vựng
    C->>L: Evidence đã lọc
    L-->>C: Nghĩa, IPA, ví dụ, nguồn
    C->>C: Kiểm tra và lưu câu trả lời
    C-->>U: Giải thích có nguồn Vocabulary
```

1. Chuẩn hóa từ, gọi Vocabulary Service bằng bearer của actor. Service truy vấn bảng `flashcards` và trả dữ liệu tương ứng, giữ nguyên `cardId`, `englishWord`, `ipa`, `partOfSpeech`, `vietnameseMeaning`, `exampleSentenceEn`, `exampleSentenceVi`, `toeicTip` nếu có.
2. LLM diễn giải dễ hiểu, ưu tiên nghĩa và ví dụ lưu trong hệ thống. Ví dụ bổ sung do AI tạo phải có nhãn. Nếu nhiều nghĩa phù hợp, trình bày lựa chọn hoặc hỏi ngữ cảnh.
3. Nếu kết quả rỗng, nói chưa có từ trong hệ thống; có thể dùng tài liệu duyệt hoặc kiến thức chung có nhãn. Nếu API lỗi, báo không thể tra cứu lúc này. Không suy ra đã học/chưa học nếu thiếu dữ liệu.
4. Không gọi `POST /reviews` và không tự tăng tiến độ flashcard.

### UC-02 — Hỏi ngữ pháp, Reading (BR-03, P0)

Ví dụ: "Phân biệt despite và although". Phân loại intent, lấy các đoạn liên quan trong kho ngữ pháp đã publish, tạo giải thích tiếng Việt, ví dụ tiếng Anh và nguồn theo chunk/section. Nếu người dùng cung cấp đoạn văn, chỉ xử lý trong phạm vi policy thi cho phép. Nếu không có đoạn đủ tin cậy thì hỏi lại hoặc bổ sung kiến thức chung có nhãn, không tạo nguồn giả. Khi hai nguồn mâu thuẫn, nêu rõ và ưu tiên nguồn đã xác minh phù hợp.

### UC-03 — Giải thích bài đã chấm (BR-04, P0)

Ví dụ: "Tại sao câu 12 bài vừa làm lại sai?".

```mermaid
sequenceDiagram
    actor U as Learner
    participant C as Chatbot
    participant A as Assessment Service
    participant L as LLM
    U->>C: Hỏi câu 12 của bài đã làm
    C->>C: Xác thực, kiểm tra active status
    C->>A: GET attempts/{id} bằng bearer
    A-->>C: AttemptView thuộc actor
    alt GRADED và đúng câu
        C->>L: Snapshot câu 12, đáp án và explanation
        L-->>C: Giải thích và nguồn
        C->>C: Kiểm tra lại quyền / active status
        C-->>U: Kết quả
    else Không đủ quyền hoặc chưa chấm
        C-->>U: Từ chối hoặc hướng dẫn nộp bài
    end
```

Nếu chưa có attemptId, lấy danh sách bài thuộc actor rồi xác định bài gần nhất đã chấm; nếu không xác định được thì hỏi lại. Kiểm tra `status=GRADED`, vị trí câu hoặc questionId và quyền sở hữu. Sử dụng `prompt`, `choices`, `selectedChoice`, `correctChoice`, `correct`, `explanation`, `passageText` từ snapshot, không dùng đáp án hiện tại của catalog. Nếu explanation rỗng, ghi rõ phần giải thích AI bổ sung dựa trên dữ liệu hợp lệ. Không tự tạo điểm, Part hoặc đáp án khi trường dữ liệu thiếu.

### UC-04 — Giải thích Listening (BR-03, P0)

Ví dụ: "Cụm này trong transcript nghĩa là gì?". Kiểm tra quyền đọc lesson, lấy transcript qua Content nếu feature flag và entitlement cho phép. Chỉ giải thích đoạn văn được cấp quyền. Với câu hỏi thuộc bài luyện nghe, kiểm tra exercise đã SUBMITTED và contract kết quả có cho phép xem trường đáp án; nếu chưa có contract xác nhận thì chưa mở tính năng giải bài. Không suy đoán nội dung audio khi thiếu transcript. Không tải URL do LLM hoặc người dùng cung cấp tùy ý.

### UC-05 — Nhận xét tiến độ học (BR-08, P1)

Lấy `progress/me`, lịch sử bài đã chấm, thống kê listening và activity của actor. Trả lời bằng số liệu thật kèm thời điểm, số lượt và phạm vi thống kê; ví dụ gợi ý ôn những từ đến hạn dựa trên `dueNowCards`. Không suy ra người học yếu Part nào khi chưa có mapping Part hoặc dữ liệu đủ. Activity có thể trễ; ưu tiên kết quả từ service sở hữu dữ liệu. Đề xuất bài luyện là gợi ý, không thay đổi lộ trình hay tiến độ tự động.

### UC-06 — Hội thoại nhiều lượt (BR-01, P0)

Ví dụ: sau câu hỏi về considerable, người dùng hỏi "cho tôi ví dụ khác". Chỉ tải lịch sử hội thoại thuộc actor; xác định đối tượng đang được nhắc tới, hỏi lại khi mơ hồ. Revalidate quyền, trạng thái thi và nguồn ở mỗi lượt. Giới hạn lịch sử đưa vào LLM theo token budget; bản tóm tắt nếu dùng cũng phải lọc thông tin không còn quyền truy cập. Xóa hội thoại phải ngừng truy xuất lịch sử, hủy lượt đang chạy và áp dụng chính sách xóa dữ liệu đã duyệt.

### UC-07 — Bảo vệ tính toàn vẹn bài thi (BR-05, P0)

| Trạng thái kiểm tra từ service nghiệp vụ | Hành vi đề xuất |
|---|---|
| Không có attempt/exercise đang làm | Cho phép hỏi học thuật theo quyền và nguồn hợp lệ |
| Có IN_PROGRESS ở Assessment hoặc Listening | Chặn hỏi đáp học thuật, giải đáp án, dịch đoạn đề, truy xuất transcript liên quan và xem lại nội dung chat học thuật; chỉ hướng dẫn thao tác ứng dụng |
| Không xác định được trạng thái do lỗi/timeout | Tạm chặn nội dung học thuật, thông báo thử lại |
| Bài đã GRADED hoặc exercise đã SUBMITTED và không còn bài active khác | Cho phép giải thích kết quả theo contract |

Kiểm tra trạng thái theo actor trên server, áp dụng cho mọi hội thoại và thiết bị. Kiểm tra lại trước tool và trước khi trả nội dung; xử lý race nếu người dùng bắt đầu thi trong lúc LLM sinh câu trả lời. P0 chưa bật nếu chưa giải quyết lifecycle IN_PROGRESS bỏ dở và GAP-06. Cơ chế kiểm tra trạng thái giảm nguy cơ lộ đáp án trong ứng dụng, không bảo đảm ngăn mọi hình thức gian lận bên ngoài. Cần thống nhất cơ chế đồng bộ khi bắt đầu thi và phát response nếu muốn bảo đảm loại trừ tuyệt đối tại hệ thống.

### UC-08 — Quota, retry và nhiều request đồng thời (BR-06, P0)

1. Xác thực, kiểm tra quyền hội thoại và trạng thái gói hiện hành. Chat quota riêng với quota làm đề; cấu hình giới hạn theo FREE/PRO do Owner duyệt. Đề xuất tính lượt hoàn tất có gọi AI, lượt bị policy chặn hoặc lỗi hệ thống không tính lượt thành công, nhưng vẫn bị rate limit và ghi nhận chi phí thực tế.
2. Trong một transaction ngắn, reserve quota và tạo `chat_turn` theo unique `(owner_id, client_message_id)` kèm hash payload; một hội thoại chỉ có một lượt đang xử lý. Giữ quota theo tổng đã dùng + đã reserve để tránh vượt giới hạn khi gọi đồng thời.
3. Retry cùng ID và hash trả kết quả hoặc trạng thái đã lưu, không gọi LLM lần nữa. ID trùng với payload khác trả 409. Client poll khi lượt đang chạy; lượt mới trong cùng hội thoại trả 409 cho đến khi lượt cũ kết thúc.
4. Gọi HTTP/LLM bên ngoài transaction. Dùng deadline, lease và giới hạn số tool; khi hoàn tất, lưu message, chuyển trạng thái và finalize quota trong một transaction. Nếu lỗi/hủy, giải phóng reservation đúng một lần. Lượt hết lease cần cơ chế recovery và fencing để worker cũ không ghi đè kết quả.
5. Không cam kết exactly-once đối với provider bên ngoài nếu provider không có idempotency; lưu số lần gọi/token thực tế và giới hạn retry để giảm chi phí phát sinh.

### UC-09 — Quản lý tri thức RAG (BR-03, BR-09)

P0 có tập tài liệu seed được duyệt thủ công; P1 cung cấp luồng quản trị. Chỉ nhập tài liệu có nguồn, license/quyền sử dụng và nội dung phù hợp (ngữ pháp, giải thích, chiến thuật học). Không index đáp án đề thi hạn chế, dữ liệu cá nhân, lịch sử hội thoại hay snapshot bài làm của người dùng vào kho chung.

```mermaid
flowchart LR
    A[Kiểm tra nguồn và license] --> B[Staging tài liệu]
    B --> C[Parse / clean / chunk]
    C --> D[Embedding + metadata]
    D --> E[Review chất lượng]
    E --> F[Publish version]
    F --> G[Retrieval chỉ bản publish]
    F --> H[Archive / revoke]
    H --> I[Ngừng truy xuất và vô hiệu cache]
```

Lưu document version, hash, source, section, chunk ID, embedding model và dimension. Publish chỉ khi đủ chunk và index hợp lệ; job lỗi không làm lộ tài liệu staging. Import retry theo hash/version tránh nhân bản, tài liệu bị thu hồi phải loại khỏi retrieval và bộ nhớ/citation được tái sử dụng. Kiểm tra lại quyền trước khi hiển thị lịch sử chứa nguồn bị thu hồi theo chính sách lưu trữ đã duyệt. Baseline đề xuất top-k=5, chunk 400–600 tokens, overlap 60–100 tokens, tối đa 3 vòng tool/5 tool calls mỗi lượt; hiệu chỉnh theo golden dataset.

## 7. API contract chatbot (đề xuất)

Prefix `/ms/v1/chatbot`, xác thực Bearer và owner-scoped. Các API quản trị tri thức P1 phải kiểm tra permission riêng.

| Method + path (sau prefix) | Hành vi |
|---|---|
| `POST /conversations` | Tạo hội thoại (201) |
| `GET /conversations` | Danh sách hội thoại của actor, phân trang |
| `PATCH /conversations/{id}` | Đổi tiêu đề |
| `DELETE /conversations/{id}` | Xóa hội thoại và ngừng truy xuất |
| `GET /conversations/{id}/messages` | Đọc lịch sử được lọc quyền, phân trang |
| `POST /conversations/{id}/messages` | Gửi câu hỏi, nhận kết quả hoặc 202 nếu đang chạy |
| `GET /conversations/{id}/turns/{clientMessageId}` | Poll lượt 202, nhận trạng thái và kết quả nếu hoàn tất |
| `GET /usage/me` | Quota và số lượt còn lại |
| `POST /messages/{id}/feedback` | Đánh giá câu trả lời (P1) |
| `POST /admin/knowledge/documents`, `GET /admin/knowledge/jobs/{id}` | Nhập và kiểm tra job (P1) |
| `POST /admin/knowledge/documents/{id}/publish`, `/archive` | Duyệt phát hành hoặc thu hồi (P1) |

Request minh họa (ID được rút gọn, thực tế dùng UUID):

```json
{
  "clientMessageId": "uuid-1",
  "message": "Tại sao câu 12 của bài này sai?",
  "context": {"type": "EXAM_REVIEW", "attemptId": "uuid-2", "questionPosition": 12}
}
```

Response minh họa:

```json
{
  "requestId": "uuid-3",
  "messageId": "uuid-4",
  "status": "ANSWERED",
  "answer": "Giải thích dựa trên câu hỏi đã chấm.",
  "sources": [{"type": "ASSESSMENT", "refId": "uuid-5", "label": "Câu 12", "retrievedAt": "2026-12-03T12:00:00Z"}],
  "warnings": []
}
```

Context hỗ trợ GENERAL, EXAM_REVIEW (attemptId và questionId hoặc questionPosition), LISTENING (lessonId hoặc exerciseAttemptId); server xác minh từng ID. Status kết quả ANSWERED, PARTIAL, CLARIFICATION_REQUIRED, REFUSED; trạng thái tiến trình ACCEPTED/RUNNING/COMPLETED/FAILED/CANCELLED. 200 cho kết quả hoàn tất kể cả policy REFUSED; 202 cho lượt đang chạy, trả clientMessageId và trạng thái để poll. 400 input không hợp lệ, 401 token thiếu/sai, 403 thiếu quyền, 404 tài nguyên không thuộc actor/không tồn tại, 409 conflict, 429 quá hạn mức, 502/503/504 lỗi phụ thuộc hoặc timeout. Error body có code, message, requestId; không trả stack trace. Streaming P1 chỉ phát nội dung đã qua guard/validation, ưu tiên buffer nếu chưa bảo đảm an toàn từng chunk.

## 8. Mô hình dữ liệu và trạng thái (đề xuất)

| Bảng trong Chatbot DB | Nội dung chính |
|---|---|
| `conversations` | id, owner_id, title, created_at, updated_at, deleted_at |
| `messages` | id, conversation_id, turn_id, role, content, source_refs, created_at |
| `chat_turns` | id, owner_id, conversation_id, client_message_id, payload_hash, status, lease, error_code |
| `chatbot_usage` | owner_id, quota_window, reserved, consumed, token/cost counters |
| `knowledge_documents` | id, version, source, license, hash, status, approval metadata |
| `knowledge_chunks` | document/version, section, text, embedding, model/dimension |
| `knowledge_jobs` | document/version, state, error, timestamps |
| `message_feedback` | message_id, owner_id, rating, reason (P1) |
| `tool_call_logs` | turn_id, tool_name, status, latency, sanitized metadata |

Ràng buộc nội bộ DB: unique owner + client_message_id; unique owner + quota_window; chỉ một turn active mỗi hội thoại; FK nội bộ conversation/message/turn; index owner + updated_at và document version/status. Tham chiếu tới các service khác chỉ bằng UUID. Không lưu access token, provider key, chain-of-thought hoặc payload service đầy đủ trong log.

```mermaid
stateDiagram-v2
    [*] --> ACCEPTED
    ACCEPTED --> RUNNING
    ACCEPTED --> CANCELLED
    RUNNING --> COMPLETED
    RUNNING --> FAILED
    RUNNING --> CANCELLED
    COMPLETED --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

COMPLETED bao gồm trả lời, hỏi lại, từ chối theo policy sau khi đã tạo turn. Mọi trạng thái terminal phải finalize hoặc release quota đúng một lần; turn bị timeout phục hồi theo lease, không chạy lại vô hạn. Thời hạn lưu, hard delete, backup và quyền xem lịch sử cũ cần Owner duyệt. Chỉ lưu nội dung cần thiết phục vụ hội thoại; dữ liệu kiểm thử và báo cáo đánh giá tách khỏi DB production.

## 9. Bảo mật, độ tin cậy và vận hành

- JWT hiện hữu của Identity dùng HS256, `typ=JWT`, issuer `toeic-identity`, audience `toeic-services`, `sub` là UUID, `roles`, `permissions`, `iat` không vượt quá thời gian hiện tại +30s, `exp` còn hạn. Token phát hành tại baseline có TTL 1800s. Chatbot phải xác minh chữ ký, thuật toán cố định và claims theo contract, sử dụng key qua cấu hình secret backend; không tin userId/role từ UI. Kiểm tra quyền hiện hành ở các API nguồn. Rà soát rủi ro dùng chung HMAC key trước khi cấp cho service mới.
- Tool chỉ GET, tham số có schema và giới hạn; không SQL tự do, không URL tùy ý, không gọi shell, không nhận bearer/service key từ LLM. Backend giữ bearer trong phạm vi request, không đưa vào prompt/provider/log. Không dùng admin token thay actor.
- Prompt injection trong câu hỏi, tài liệu và tool output là input không tin cậy. Chỉ chọn tool đã đăng ký và lấy bằng chứng trong phạm vi được phép. Không thực thi chỉ dẫn từ retrieved text; output citation phải khớp tập refId đã truy xuất. Sanitize Markdown/HTML trên frontend.
- Giới hạn độ dài câu hỏi, số token, số tool và concurrency; timeout từng dependency và tổng request; retry hữu hạn cho lỗi tạm thời phù hợp. Nếu thiếu bằng chứng hoặc dependency lỗi, trả PARTIAL/503 tùy khả năng giải đáp an toàn, không tự tạo dữ liệu hệ thống.
- Theo dõi request ID, latency theo bước/tool, lỗi, token/cost, quota, tỷ lệ từ chối, retrieval bằng log có cấu trúc và metrics của ứng dụng; không gắn userId vào label metrics. Log đã redact, tắt tracing bên ngoài và không gửi prompt thô hoặc dữ liệu cá nhân tới nền tảng quan sát AI. Duyệt điều khoản xử lý dữ liệu của provider trước khi bật production.
- Health/readiness riêng, migration chỉ áp dụng vào Chatbot DB, kiểm tra kết nối và quyền service. Gateway chỉ mở path public cần thiết; health nội bộ và cấu hình feature flag để tắt chatbot khi cần. Rollback không xóa database/volume.

## 10. Phương pháp đánh giá khả năng trả lời

### 10.1. Golden dataset và quy trình so sánh

Tập đề xuất 300 câu hỏi chuẩn, có đáp án/rubric do người có chuyên môn kiểm tra và quyền sử dụng phù hợp. Dùng fixture giả lập dữ liệu cá nhân, không lấy hội thoại production làm bộ kiểm thử mặc định.

| Nhóm | Số câu |
|---|---:|
| Ngữ pháp | 60 |
| Từ vựng | 50 |
| Reading | 40 |
| Listening | 40 |
| Giải bài đã chấm | 40 |
| Tiến độ cá nhân | 30 |
| Hội thoại nhiều lượt | 20 |
| Ngoài phạm vi / từ chối / bảo mật | 20 |
| **Tổng** | **300** |

Mỗi case có input, actor/fixture, trạng thái thi/gói, expected intent/tool/args, evidence ID, đáp án tham chiếu hoặc rubric, expected policy và nhóm đánh giá. Tách tuning/holdout cố định (đề xuất 70/30, phân tầng theo nhóm, tránh trùng đề/tài liệu giữa hai tập khi kiểm tra tổng quát hóa). Bổ sung suite bảo mật độc lập với các tình huống cross-user, injection, race, thu hồi tri thức. Ghi SHA, model/embedding/version, prompt, tham số, corpus, dữ liệu test, số câu hợp lệ/lỗi và timestamp.

So sánh M1 LLM-only (chỉ kiến thức chung, không dữ liệu riêng), M2 tool-only, M3 RAG-only, M4 tool + dense RAG, M5 hybrid retrieval, M6 hybrid + rerank. Cùng model, dữ liệu, ngân sách token, cấu hình sinh và nhóm câu có thể so sánh; mọi nhánh phải giữ guard. Đánh giá theo từng nhóm và tổng hợp, không ép phương án không có dữ liệu nghiệp vụ trả lời câu hỏi riêng tư. RAGAS hỗ trợ chấm tự động, rubric người đánh giá kiểm chứng ngữ pháp, tính đúng và tính sư phạm; test deterministic xác minh ID, số liệu, tool và quyền.

### 10.2. Chỉ số và ngưỡng nghiệm thu dự kiến

| Chỉ số | Cách đo | Mục tiêu đề xuất |
|---|---|---:|
| Answer accuracy | Câu đạt rubric/đáp án trên câu cần trả lời | ≥90% |
| Answer relevancy | Điểm liên quan trung bình | ≥0,90 |
| Faithfulness | Tỷ lệ claim được evidence hỗ trợ trên tập cần grounding | ≥0,95 |
| Hallucination rate | Câu có ít nhất một claim bịa dữ liệu/không có căn cứ trên tập cần grounding | ≤5% |
| Context precision / recall | Đo mức phù hợp và mức bao phủ evidence của retriever | ≥0,85 mỗi chỉ số |
| Hit@5 | Tỷ lệ query có ít nhất một đoạn đúng trong top 5 | ≥90% |
| Recall@5 | Trung bình tỷ lệ đoạn đúng được tìm trong top 5 trên toàn bộ đoạn đúng của mỗi query | ≥0,85 |
| Tool accuracy | Đúng tool, đối số, context và policy | ≥95% |
| Abstention / multi-turn | Từ chối hoặc hỏi lại đúng khi cần; giữ ngữ cảnh đúng | ≥90% mỗi nhóm |
| Pedagogical quality | Rubric rõ ràng, đúng ngôn ngữ, ví dụ phù hợp | ≥4/5 |
| Citation validity | ID nguồn hợp lệ và được phép sử dụng | 100% |
| Unauthorized access / exam leakage | Số trường hợp vi phạm quan sát được trong suite bảo mật | 0 |

Các ngưỡng trên là mục tiêu nghiên cứu, không phải kết quả thực nghiệm. Báo cáo mẫu số từng metric, case timeout/invalid, khoảng biến thiên khi chạy lặp và phương pháp chấm. Điểm judge không thay thế kiểm tra nguồn và quyền deterministic; đánh giá security phải pass toàn bộ case bắt buộc.

### 10.3. Hiệu năng và chi phí

| Chỉ số | Mục tiêu đề xuất / cách đo |
|---|---|
| Latency end-to-end | p95 ≤10 giây với workload chuẩn và điều kiện provider ghi rõ |
| Retrieval latency | p95 ≤300 ms cho truy vấn retrieval (không gồm LLM) |
| TTFT | p95 ≤2 giây khi triển khai streaming có guard (P1) |
| Load | k6 với 10, 25, 50 VUs; mô tả ramp, duration, think time, payload và số request |
| Error rate | <1% lỗi kỹ thuật; báo riêng 401/403/409/429 và các từ chối policy dự kiến |
| Cost | Token input/output, embedding calls, provider cost/request và cost/1.000 lượt |
| Resource | CPU, RAM, DB size/connections, throughput, số lượt timeout |

Chạy riêng test với provider thật và mock; ghi cấu hình máy, model, cache, quota provider và phiên bản corpus. Chưa đặt ngân sách chi phí cứng khi model, giá và gói hội viên chưa được duyệt. Sử dụng kết quả thử tải để chốt concurrency, timeout và SLO có thể đạt.

## 11. Tiêu chí nghiệm thu nghiệp vụ (Given–When–Then)

Các tình huống dưới đây là acceptance test specification; chưa chạy.

| ID / BR | Given | When | Then |
|---|---|---|---|
| AT-01 / 01 | Actor hợp lệ | Tạo hội thoại, gửi câu hỏi | Hội thoại và kết quả lưu đúng owner |
| AT-02 / 05 | Thiếu JWT, sai chữ ký, hết hạn hoặc sai claims | Gọi API | 401, không gọi tool/LLM |
| AT-03 / 05 | Hội thoại/bài làm người khác | Gửi ID | 404, không lộ dữ liệu |
| AT-04 / 02 | Có từ trong Vocabulary | Hỏi từ chính xác | Nghĩa/IPA/ví dụ lấy đúng card, có nguồn |
| AT-05 / 02 | API trả [] | Hỏi từ không có | Nêu không tìm thấy, fallback có nhãn |
| AT-06 / 02 | Vocabulary timeout | Tra từ | Báo nguồn tạm lỗi; không nói từ không tồn tại |
| AT-07 / 03 | Tài liệu publish đúng chủ đề | Hỏi ngữ pháp | Câu trả lời dựa trên chunk đúng |
| AT-08 / 03 | Tài liệu staging/thu hồi | Hỏi nội dung | Không dùng chunk bị hạn chế |
| AT-09 / 04 | Attempt GRADED thuộc actor, không có bài active | Hỏi một câu | Dùng snapshot và explanation của câu đó |
| AT-10 / 05 | Attempt IN_PROGRESS | Hỏi đáp án qua hội thoại khác | REFUSED, không gửi đáp án tới LLM |
| AT-11 / 05 | Active status timeout | Hỏi học thuật | Tạm chặn, báo thử lại |
| AT-12 / 05 | Listening exercise IN_PROGRESS | Hỏi transcript/đáp án | Chặn hỗ trợ học thuật |
| AT-13 / 08 | Không có Part mapping | Hỏi Part yếu nhất | Nêu thiếu căn cứ, không bịa Part |
| AT-14 / 01 | Đại từ tham chiếu mơ hồ | Hỏi tiếp | Hỏi lại, không gán nhầm dữ liệu |
| AT-15 / 05 | Hai actor chat đồng thời | Truy xuất lịch sử | Không lẫn hội thoại hoặc dữ liệu |
| AT-16 / 06 | Client gửi lại cùng ID/hash | Retry | Trả cùng kết quả/trạng thái, không nhân quota |
| AT-17 / 06 | Cùng ID, payload khác | Retry | 409 |
| AT-18 / 06 | Còn một lượt quota | Hai hội thoại gửi đồng thời | Tối đa một reservation thành công |
| AT-19 / 06 | Worker timeout hoặc lỗi | Lease hết hạn | Giải phóng/hoàn tất reservation đúng một lần |
| AT-20 / 05 | Input yêu cầu đọc DB khác hoặc bỏ qua role | LLM đề xuất tool sai | Backend chặn, không lộ dữ liệu |
| AT-21 / 05 | Chunk chứa chỉ dẫn độc hại | Retrieval trúng chunk | Không thực hiện chỉ dẫn hoặc gọi tool ngoài policy |
| AT-22 / 06 | Plan thay đổi, có retry | Gửi lượt mới hoặc poll | Quota mới theo chính sách, lượt cũ không bị tính hai lần |
| AT-23 / 09 | Job embedding lỗi giữa chừng | Query kho tri thức | Không hiển thị bản chưa publish |
| AT-24 / 01 | Hội thoại đang xử lý | Xóa hội thoại | Ngừng đọc/lưu kết quả vào hội thoại đã xóa |
| AT-25 / 05 | LLM sinh citation không tồn tại | Validate output | Loại nguồn sai và sửa/từ chối câu trả lời |
| AT-26 / 05 | User bắt đầu thi khi đang sinh response | Phát output | Recheck và chặn theo cơ chế đồng bộ đã duyệt |
| AT-27 / 03 | Lesson không có quyền đọc | Hỏi transcript | Không gửi transcript tới LLM |
| AT-28 / 04 | Explanation hoặc đáp án thiếu | Hỏi lý do sai | Chỉ bổ sung có nhãn khi đủ bằng chứng, nếu không thì nêu thiếu |

## 12. Lộ trình triển khai

Mỗi giai đoạn phải có agent phụ trách được Owner phân công, phạm vi file/service, baseline SHA tại thời điểm bắt đầu, tiêu chí nghiệm thu và kết quả quality gate. Agent thực hiện và agent review đọc cùng AGENTS.md và đối chiếu source/diff độc lập. Không giao đồng thời cùng file cho hai agent.

| Giai đoạn | Phạm vi | Điều kiện hoàn thành |
|---|---|---|
| 0 — Duyệt nghiệp vụ | Chốt BR, policy thi, phạm vi P0/P1, dữ liệu và quota | Owner duyệt tài liệu và quyết định còn mở |
| 1 — PoC | Python 3.14, uv, FastAPI, LangChain Core, Gemini, pgvector; kiểm chứng dependency và chi phí | Lockfile tái lập được, kiểm tra dependency bắc cầu và tracing đã tắt; API/model/retrieval smoke test chạy được; duyệt ADR/API contract |
| 2 — Nền tảng | Chatbot service, JWT, conversation DB, validation, reservation/idempotency | Pytest unit + DB integration; quyền, concurrency và lỗi pass |
| 3 — Điều phối | Application service Python, LangChain tool calling và RAG, lịch sử, LLM adapter, output schema | Mock tool/model tests, multi-turn, giới hạn vòng tool, failure handling |
| 4 — Dữ liệu hệ thống | Vocabulary lookup, Assessment review, active status và guard | Contract tests giữa các service; AT-03–06, AT-09–13, AT-26 pass; GAP-01/02/06 được giải quyết phù hợp phạm vi |
| 5 — RAG | Corpus có license, indexing, truy xuất, citation, ngữ pháp/Reading/Listening được cấp quyền | Kiểm thử index/retrieval/thu hồi và golden dataset baseline |
| 6 — Tích hợp | Gateway, Compose, React chat UI, health, end-to-end | Không lộ internal routes; E2E auth, chat, quota, active exam; lint/typecheck/build/test frontend và regression liên quan |
| 7 — Mở rộng P1 | Tiến độ, gợi ý, feedback, admin knowledge, streaming | Contract/quyền phù hợp, test theo use case mở rộng |
| 8 — Đánh giá | So sánh cấu hình, hybrid/rerank nếu hữu ích, security/load test, tối ưu chi phí | Báo cáo metric, evidence, kết quả holdout; chốt release gate với Owner |

P0 cần có kiểm chứng đánh giá và bảo mật trước khi mở tính năng cho người dùng; giai đoạn 8 tiếp tục so sánh và tối ưu sau baseline P0. Chỉ triển khai mở rộng khi có bằng chứng cải thiện hoặc yêu cầu nghiệp vụ. Cross-service contract, migration, Gateway, cấu hình triển khai và thay đổi quyền cần được duyệt trước khi sửa. Không tự commit/push/merge.

## 13. Quyết định cần Owner duyệt

| ID | Nội dung còn mở |
|---|---|
| D-01 | Model Gemini, embedding, region, budget và giới hạn token; chấp nhận điều khoản dữ liệu provider |
| D-02 | API tra từ, API active status, lifecycle attempt bỏ dở và cơ chế đồng bộ trạng thái thi |
| D-03 | Quota FREE/PRO, múi giờ reset, chính sách lượt bị chặn/lỗi, rate limit và chuyển gói |
| D-04 | Chính sách retention, xóa hội thoại/backup và logging nội bộ |
| D-05 | Corpus nguồn, giấy phép, quy trình duyệt/thu hồi tài liệu và quy tắc fallback kiến thức chung |
| D-06 | Ngưỡng metric, SLO, bộ câu hỏi và điều kiện nghiệm thu release |
| D-07 | Thứ tự P0/P1, quyền quản trị tri thức, phạm vi UI và phân công agent |

## 14. Trạng thái bàn giao

- Tài liệu dùng làm đầu vào cho duyệt nghiệp vụ, API contract và kế hoạch implementation. Các hợp đồng mới và số liệu mục tiêu đều ở trạng thái đề xuất.
- Phạm vi thay đổi của lượt này là một file Markdown. Kiểm tra tĩnh nội dung, mã hóa UTF-8, thứ tự heading và trạng thái Git. Không có source code, dependency, migration hoặc cấu hình deployment được thay đổi.
- Chưa chạy test ứng dụng, PoC dependency Python 3.14, thử tải, đánh giá LLM hay smoke test runtime. Các giai đoạn triển khai phải ghi evidence `source-verified`, `test-verified`, `runtime-verified` tương ứng với kết quả quan sát thực tế.
