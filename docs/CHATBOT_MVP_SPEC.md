# Đặc tả kỹ thuật Chatbot MVP — M1 chào hỏi, M2 từ vựng và mẹo làm bài

| Thuộc tính | Giá trị |
|---|---|
| Phiên bản | 0.1 — 17/12/2026 |
| Trạng thái | DRAFT — chờ Owner duyệt các quyết định ở mục 12 |
| Baseline khảo sát | `develop-micro` — `2cdbc03` |
| Tài liệu cha | [CHATBOT_BUSINESS_FLOW.md](CHATBOT_BUSINESS_FLOW.md) v0.2 (đặc tả nghiệp vụ tổng thể) |
| Phạm vi | Service `chatbot-service` (Python), Gateway, Compose, UI chat tối thiểu |

Tài liệu này cắt lát MVP từ đặc tả nghiệp vụ tổng thể. Những gì không ghi ở đây thì giữ theo tài liệu cha. Chỗ nào khác tài liệu cha đều được ghi rõ ở mục 13.

Mức bằng chứng:
- Các API hiện hữu ở mục 4 là **source-verified** tại `2cdbc03`.
- Các phần còn lại là đề xuất.
- Chưa có kết quả test-verified hoặc runtime-verified nào cho chatbot.

---

## 1. Mục tiêu và phạm vi

| Mốc | Người dùng nhận được | Không thuộc mốc này |
|---|---|---|
| **M1 — Chào hỏi** | Đăng nhập; tạo hội thoại; chào hỏi, cảm ơn, tạm biệt, hỏi "bạn làm được gì"; câu ngoài phạm vi được từ chối lịch sự; xem và xóa lịch sử của chính mình | Mọi câu trả lời học thuật |
| **M2 — Từ vựng và mẹo làm bài** | Tra nghĩa từ trong kho Vocabulary; mẹo làm bài theo Part (RAG trên kho mẹo đã duyệt); gợi ý đề luyện đang publish theo Part | Giải thích bài đã chấm (UC-03), Listening transcript (UC-04), tiến độ cá nhân (UC-05), streaming, quản trị tri thức qua UI |

### 1.1. Quy tắc nền áp dụng cho cả hai mốc

1. Chatbot **không đọc đáp án** của bất kỳ đề nào ở M1 và M2: không gọi Assessment, không gọi quiz snapshot nội bộ, không đưa trường `correct` hay explanation của câu hỏi vào kho tri thức.
2. Chatbot **không giải đề**. Khi người dùng dán một câu hỏi trắc nghiệm và hỏi đáp án, chatbot trả `REFUSED`, chỉ hướng dẫn cách tiếp cận dạng câu đó và gợi ý mẹo. Vì M1/M2 không có đường nào lấy dữ liệu bài làm, quy tắc này thay cho exam guard (UC-07) cho tới khi GAP-06 được giải quyết.
3. **Chỉ được đọc.** Chatbot không lưu thẻ, không tạo review, không thay đổi gói hội viên.
4. Mọi lời gọi sang service khác đều **dùng bearer của chính actor**, không dùng `X-Service-Key`. Chatbot không có quyền rộng hơn người dùng.

---

## 2. Kiến trúc

```mermaid
flowchart LR
    UI[frontend/ React] --> GW[Nginx Gateway]
    GW -->|/ms/v1/chatbot/| API[chatbot-service FastAPI]
    API --> APP[ChatApplicationService]
    APP --> ROUTER[IntentRouter]
    APP --> LLM[GeminiAdapter - LangChain Core]
    APP --> VOC[VocabularyClient]
    APP --> CAT[ContentCatalogClient]
    APP --> KB[KnowledgeRetriever]
    VOC -->|GET /ms/v1/vocabulary/lookup| VS[vocabulary-service]
    CAT -->|GET /ms/v1/contents/quizzes| CS[content-service]
    KB --> DB[(chatbot-db Postgres 17 + pgvector)]
    API --> DB
```

- **Bounded context thứ 7:** sở hữu `chatbot-db`; chỉ tham chiếu ra ngoài bằng UUID.
- **Lời gọi sang service khác:** đi trong mạng Compose bằng tên service, không đi vòng qua Gateway. Mỗi lời gọi chuyển nguyên bearer của actor.
- **M1/M2 không cần RabbitMQ** và không thay đổi service Java nào (xem mục 12, D-M2).

### 2.1. Công nghệ (theo quyết định đã chốt trong tài liệu cha)

| Thành phần | Lựa chọn |
|---|---|
| Runtime | Python 3.14, `uv` + `uv.lock`, image `python:3.14-slim`, user không phải root (uid 10001) |
| API | FastAPI, Uvicorn, Pydantic v2, pydantic-settings |
| AI | `langchain-core` + `langchain-google-genai`; **không dùng** `langchain` v1 agent/LangGraph; `LANGSMITH_TRACING=false` |
| Dữ liệu | SQLAlchemy 2 (async) + asyncpg, `pgvector`, Alembic |
| Tích hợp | HTTPX async, PyJWT |
| Chất lượng | ruff, mypy `--strict`, pytest, pytest-asyncio, respx |

PoC phải xác nhận toàn bộ dependency chạy được trên Python 3.14. Nếu một thư viện chưa hỗ trợ, dừng lại và báo Owner, không tự hạ phiên bản Python.

### 2.2. Cấu trúc thư mục

```text
chatbot-service/
  pyproject.toml  uv.lock  Dockerfile  alembic.ini  .python-version
  app/
    main.py                     # tạo app, đăng ký router, health
    settings.py                 # pydantic-settings, fail-closed khi thiếu cấu hình
    entrypoints/
      conversations.py          # router hội thoại + messages
      schemas.py                # Pydantic request/response
      errors.py                 # exception handler -> ErrorResponse
    core/                       # KHÔNG import fastapi / sqlalchemy / langchain / httpx
      models.py                 # Conversation, Turn, Message, Intent, AnswerStatus, SourceRef
      chat_service.py           # use case gửi tin nhắn (mục 6)
      intent.py                 # luật nhanh + hợp đồng phân loại
      policy.py                 # từ chối giải đề, ngoài phạm vi, giới hạn input
      prompts.py                # system prompt và template (text thuần)
      ports.py                  # Protocol: LlmPort, EmbeddingPort, VocabularyPort, CatalogPort,
                                #           DenseSearchPort, KeywordSearchPort, ChatRepository
      retrieval.py              # gộp RRF, giới hạn mỗi tài liệu, nới lọc Part, quy tắc ngưỡng (7.3)
    adapters/
      security.py               # verify JWT -> Actor
      bm25_index.py             # KeywordSearchPort: tokenizer + Okapi BM25 trong bộ nhớ (7.3.2)
      gemini_llm.py             # LlmPort qua langchain-google-genai
      gemini_embedding.py
      vocabulary_client.py      # VocabularyPort
      content_client.py         # CatalogPort
    data/
      db.py  repositories.py  knowledge_repository.py
    jobs/
      purge.py                  # xóa hẳn hội thoại đã xóa mềm quá 30 ngày (mục 9.5)
  migrations/versions/          # Alembic
  knowledge/{tips,grammar,vocabulary}/*.md  # kho kiến thức TOEIC (mục 7)
  scripts/ingest_knowledge.py   # nạp và embed kho mẹo
  tests/unit/  tests/integration/  tests/eval/
```

Quy tắc phân tầng giữ như các service Java:
- `core` chỉ phụ thuộc vào `ports`.
- `entrypoints` không chứa logic nghiệp vụ.
- Adapter chỉ được lắp vào nhau ở `main.py`.

---

## 3. Xác thực và phân quyền

Tại `2cdbc03`, mọi service tự kiểm tra JWT (source-verified ở `*/adapters/security/TokenService.java`). Chatbot làm giống hệt:

| Kiểm tra | Giá trị bắt buộc |
|---|---|
| Header | `alg = HS256`, `typ = JWT`; từ chối mọi `alg` khác, kể cả `none` |
| Chữ ký | HMAC-SHA256 với `JWT_SECRET` (dùng chung trong `.env`, tối thiểu 32 ký tự) |
| Claims | `iss = toeic-identity`, `aud = toeic-services`, `sub` là UUID, `exp` còn hạn, `iat` không quá hiện tại + 30 giây |
| Actor | `roles`, `permissions` lấy từ token; ADMIN được mọi quyền |

- **Ai được chat:** mọi tài khoản đăng nhập (LEARNER, TEACHER, ADMIN). Chưa đăng nhập thì trả 401.
- **Tra từ chỉ dành cho LEARNER:** `GET /ms/v1/vocabulary/lookup` gọi `requireLearner`, nên TEACHER/ADMIN sẽ nhận 403 (source-verified). Khi đó chatbot trả `PARTIAL` với thông báo "Tra từ trong kho hiện chỉ dành cho tài khoản học viên", không giả lập kết quả.
- Không bao giờ đưa bearer token vào prompt, vào log hay gửi sang provider.

---

## 4. Tích hợp với service hiện có (source-verified tại `2cdbc03`)

| Port | API | Hành vi cần xử lý |
|---|---|---|
| `VocabularyPort.lookup(word)` | `GET /ms/v1/vocabulary/lookup?word=` (vocabulary-service) | Chỉ LEARNER. Chuẩn hóa: bỏ dấu câu ở hai đầu, chuyển về chữ thường, regex `[a-z]+(?:['-][a-z]+)*`, tối đa 120 ký tự. Chỉ tìm thẻ thuộc deck **đã publish**, khớp đúng headword. `200` trả `cardId, deckId, englishWord, ipa, partOfSpeech, vietnameseMeaning, exampleSentenceEn, exampleSentenceVi, toeicTip, saved`; `404 WORD_NOT_FOUND`; `400` khi từ không hợp lệ; `403` khi không phải LEARNER. Gateway có rate limit 60 request/phút cho route này (chatbot gọi nội bộ nên không đi qua limit đó, cần tự giới hạn, xem mục 9). |
| `CatalogPort.list_published()` | `GET /ms/v1/contents/quizzes` (content-service) | Danh sách đề đã publish, **không có đáp án**: `id, title, part, premium, count`. Chatbot lọc theo Part ở phía mình; đề `premium` chỉ được gắn nhãn PRO, chatbot không tự kiểm tra gói của người dùng. |

Chatbot **không gọi membership-service** ở M1/M2, vì không có hạn mức lượt chat (D-M3).

**Quy ước lỗi chung cho mọi port:**
- Phân biệt rõ "không có dữ liệu" (404 hoặc danh sách rỗng) với "service lỗi" (timeout, 5xx).
- Lỗi service thì trả `PARTIAL` kèm cảnh báo `SOURCE_UNAVAILABLE`, **không** được nói "từ này không tồn tại".
- Timeout mỗi lời gọi 3 giây; retry 1 lần với lỗi kết nối, không retry với 4xx.

**Không dùng ở M1/M2:**
- `GET /ms/v1/contents/quizzes/{id}`: trả cả nội dung câu hỏi, có nguy cơ thành công cụ giải đề.
- Mọi API của Assessment và các route `/internal/`.

---

## 5. Intent

| Intent | Mốc | Cách nhận diện | Nguồn trả lời | Có gọi LLM |
|---|---|---|---|---|
| `GREETING` | M1 | Luật: câu ngắn (≤ 6 từ) chỉ gồm lời chào, cảm ơn hoặc tạm biệt (tiếng Việt và tiếng Anh) | Template có sẵn, chọn ngẫu nhiên trong vài mẫu | Không |
| `CAPABILITIES` | M1 | Luật + LLM: "bạn làm được gì", "help" | Template mô tả tính năng đang bật theo feature flag | Không |
| `SMALL_TALK` | M1 | LLM phân loại | LLM trả lời ngắn, thân thiện, kéo người dùng về việc học TOEIC | Có |
| `OUT_OF_SCOPE` | M1 | LLM phân loại | Từ chối lịch sự kèm gợi ý những gì chatbot làm được | Có |
| `EXAM_SOLVING` | M1 | LLM phân loại: có lựa chọn A/B/C/D, hoặc "đáp án là gì" | `REFUSED` + hướng dẫn dạng câu, gợi ý mẹo (M2) | Có |
| `VOCABULARY` | M2 | LLM phân loại kèm trích xuất `word` | Vocabulary lookup → LLM diễn giải | Có |
| `TOEIC_TIP` | M2 | LLM phân loại kèm `part` (1–7) nếu có | RAG trên kho mẹo | Có |
| `PRACTICE_SUGGESTION` | M2 | LLM phân loại kèm `part` | Catalog → danh sách đề | Có |
| `CLARIFY` | M1 | Độ tin cậy thấp hoặc thiếu tham số | Hỏi lại | Có |

Quy tắc định tuyến:
1. **Luật chạy trước.** `GREETING` và `CAPABILITIES` không gọi LLM, nên không tốn chi phí và không bị tính vào rate limit LLM (mục 9.2).
2. **Phân loại bằng structured output** (`with_structured_output`, schema Pydantic gồm `intent`, `confidence`, `word?`, `part?`, `language`). `confidence < 0.6` thì chuyển sang `CLARIFY`.
3. **Intent của M2 bị tắt bằng feature flag** (`CHATBOT_FEATURE_VOCAB`, `CHATBOT_FEATURE_TIPS`) thì trả lời "tính năng sắp có".
4. **Tham số do LLM trích xuất là dữ liệu chưa tin cậy.** `word` phải qua cùng regex với vocabulary-service trước khi gọi; `part` phải là số nguyên 1–7.
5. **M2 không dùng tool calling tự do.** Application service gọi port trực tiếp theo intent, vì mỗi intent chỉ có một nguồn dữ liệu. `bind_tools` để dành cho giai đoạn sau, khi một câu hỏi cần nhiều nguồn.
6. **Ngôn ngữ trả lời theo ngôn ngữ câu hỏi**, mặc định tiếng Việt; ví dụ minh họa bằng tiếng Anh.

---

## 6. Luồng xử lý một lượt chat

```mermaid
sequenceDiagram
    actor U as Người dùng
    participant API as FastAPI
    participant S as ChatApplicationService
    participant DB as chatbot-db
    participant R as IntentRouter
    participant X as Port (Vocab/Catalog/KB)
    participant L as Gemini
    U->>API: POST /conversations/{id}/messages {clientMessageId, message}
    API->>API: Verify JWT, validate input
    API->>S: send(actor, conversationId, clientMessageId, message)
    S->>DB: TX1: kiểm tra sở hữu hội thoại, idempotency, 1 lượt đang chạy
    alt Trùng clientMessageId + cùng hash
        S-->>U: Trả kết quả đã lưu (không gọi LLM)
    end
    S->>R: Phân loại (luật, rồi LLM)
    R->>L: structured output (khi cần)
    S->>X: Lấy evidence theo intent (bearer của actor)
    S->>L: Sinh câu trả lời từ evidence
    S->>S: Validate: citation thuộc evidence, độ dài, policy
    S->>DB: TX2: lưu message + sources, số token, turn COMPLETED
    S-->>U: 200 {status, answer, sources, warnings}
```

**Transaction**
- **TX1** và **TX2** là transaction ngắn. Lời gọi HTTP và LLM chạy **ngoài** transaction.
- **Idempotency:** unique `(owner_id, client_message_id)`, kèm `payload_hash = sha256(conversationId + message)`.
  - Cùng ID, cùng hash, lượt đã xong: trả lại kết quả đã lưu.
  - Cùng ID, cùng hash, lượt còn đang chạy: 409 `TURN_IN_PROGRESS`.
  - Cùng ID, khác hash: 409 `IDEMPOTENCY_CONFLICT`.
- **Mỗi hội thoại chỉ có một lượt `RUNNING`:** đảm bảo bằng partial unique index. Gửi lượt mới khi lượt cũ chưa xong thì trả 409 `TURN_IN_PROGRESS`.
- **Lease:** mỗi turn có `lease_expires_at = now + 60s`. Turn hết lease sẽ được request kế tiếp chuyển sang `FAILED`. Bước ghi ở TX2 yêu cầu `status = 'RUNNING' AND lease_expires_at > now()` **và** hội thoại chưa bị xóa (`deleted_at IS NULL`); nếu không thỏa thì bỏ kết quả, không ghi đè.

**Lịch sử hội thoại:** chỉ lấy tối đa 6 message gần nhất của chính hội thoại đó, cắt theo ngân sách 2.000 token.

**Thời gian:** tổng deadline mỗi lượt 25 giây. Hết hạn thì turn chuyển `FAILED` và trả 504 `UPSTREAM_TIMEOUT`.

**Kiểm tra output (validate)**
- `sources` trong response chỉ được chứa ID có trong evidence của lượt đó. ID lạ bị loại bỏ và thêm cảnh báo `CITATION_REMOVED`.
- Câu trả lời dài quá 2.000 ký tự thì cắt bớt.
- Câu trả lời trả về dạng Markdown thuần; frontend phải sanitize trước khi render.

---

## 7. Kho mẹo làm bài (M2)

Content-service hiện **không có** thực thể mẹo hay chiến thuật. Grep tại `2cdbc03` chỉ thấy trường `toeic_tip` của flashcard trong vocabulary-service. Vì vậy M2 đề xuất kho mẹo **do chatbot sở hữu** (quyết định D-M2, mục 12).

### 7.1. Nguồn và định dạng
- Kho `chatbot-service/knowledge/` gồm mẹo từng Part và chiến thuật thi thử, ngữ pháp và từ vựng theo chủ đề. Lệnh ingest quét cả ba thư mục con theo mặc định. Dùng `--dir` để nạp riêng một thư mục.
- Mỗi file bắt đầu bằng front matter:

```yaml
---
doc_id: part5-grammar-tips        # ổn định, dùng làm khóa
version: 1
part: 5                            # 1-7, hoặc null cho mẹo chung
language: vi
title: Mẹo Part 5 — Incomplete Sentences
source: "Nhóm phát triển TOEIC app"
license: "internal"
status: PUBLISHED                  # DRAFT | PUBLISHED | ARCHIVED
reviewed_by: "<tên người duyệt>"
---
```

- **Không đưa vào kho:** đáp án hay explanation của đề trong hệ thống, dữ liệu cá nhân, nội dung chép từ sách có bản quyền mà không có giấy phép.

### 7.2. Nạp dữ liệu và chunking
1. Chạy `uv run python scripts/ingest_knowledge.py`. Lệnh idempotent theo `(doc_id, version, content_sha256)`.
2. **Chia theo cấu trúc Markdown, không cắt theo độ dài cố định:** mỗi mục `##`/`###` (một mẹo trọn ý) là một chunk.
   - Kích thước mục tiêu 150–400 token, đếm bằng hàm đếm token của Gemini, không ước lượng theo số từ.
   - Mục dài hơn 500 token thì tách theo đoạn văn, chồng lặp 1 đoạn (khoảng 50 token).
   - Mục ngắn giữ nguyên, không ghép với mục khác.
3. **Header ngữ cảnh:** mỗi chunk lưu `context_header = "<title> › <heading cha> › <heading>"`. Header được ghép vào đầu `text` khi tạo embedding và khi đánh index BM25.
4. Mỗi chunk giữ `doc_id`, `version`, `section`, `part`, `ordinal`.
5. **Embedding:** tính bằng model cấu hình trong `GEMINI_EMBEDDING_MODEL`, với `task_type = RETRIEVAL_DOCUMENT` cho chunk và `RETRIEVAL_QUERY` cho câu hỏi.
   - Số chiều cấu hình bằng `GEMINI_EMBEDDING_DIM` (đề xuất 768). Vector được chuẩn hóa L2 trước khi lưu.
   - Số chiều nằm trong migration và **phải khớp với model**; lúc khởi động service kiểm tra, nếu lệch thì dừng (fail-closed).
   - Tên model, các mức số chiều và yêu cầu chuẩn hóa phải được xác nhận ở T1.
6. **Publish nguyên tử:** ghi toàn bộ chunk của version mới với trạng thái `STAGING`, rồi trong một transaction:
   - chuyển version mới sang `PUBLISHED` và version cũ sang `ARCHIVED`;
   - tăng `knowledge_revision.revision` thêm 1 (xem 7.3.2).
7. Tài liệu chuyển sang `ARCHIVED` thì ngừng được truy xuất ngay ở cả nhánh vector lẫn BM25.

### 7.3. Truy xuất: hybrid dense + BM25, gộp bằng RRF

```
câu hỏi + lịch sử ─► (cùng lần gọi phân loại intent) search_query độc lập + part
   ├─► Dense: pgvector cosine, lọc PUBLISHED + part        → 20 ứng viên
   └─► BM25:  index trong bộ nhớ, lọc PUBLISHED + part      → 20 ứng viên
          └─► RRF ─► tối đa 2 chunk/tài liệu ─► top 4 ─► ngưỡng ─► sinh câu trả lời / "chưa có mẹo"
```

#### 7.3.1. Viết lại câu hỏi
Structured output của bước phân loại intent (mục 5) có thêm trường `search_query`: câu hỏi đã được viết lại thành câu độc lập dựa trên lịch sử. Ví dụ: "còn Part 7 thì sao?" thành "mẹo làm Part 7". Hai nhánh tìm kiếm dùng `search_query`, không dùng câu gốc. Bước này không tốn thêm lượt gọi LLM. MVP chưa dùng HyDE hay multi-query.

#### 7.3.2. Nhánh từ khóa: BM25 (Okapi)
- **Vị trí:** adapter `adapters/bm25_index.py`, implement `KeywordSearchPort`. Core không biết thuật toán cụ thể.
- **Công thức:** Okapi BM25 với `k1 = 1.2`, `b = 0.75` (cấu hình bằng `CHATBOT_BM25_K1`, `CHATBOT_BM25_B`).
  - IDF dạng `ln(1 + (N − df + 0.5)/(df + 0.5))`, luôn dương.
  - `N` và `df` chỉ tính trên các chunk `PUBLISHED`.
- **Trọng số theo trường (BM25F rút gọn):** token của `context_header` được tính 2 lần, token của thân chunk tính 1 lần.
- **Tách token (tokenizer)** dùng cho cả chunk lẫn câu hỏi. Không dùng word segmentation tiếng Việt ở MVP.
  1. Chuẩn hóa Unicode NFC, chuyển về chữ thường; thay `’` bằng `'` và các loại gạch ngang bằng `-`.
  2. Tách theo ký tự không phải chữ hoặc số. Giữ từ có `'` hoặc `-` bên trong (ví dụ `well-known`). Giữ số để "part 5" khớp đúng.
  3. Mỗi token sinh thêm một bản bỏ dấu (`mẹo` → `mẹo` và `meo`), để câu hỏi gõ không dấu vẫn khớp.
  4. Thêm bigram của các âm tiết liền kề (`từ loại` → `từ_loại`), để cụm từ tiếng Việt có điểm cao hơn từng âm tiết rời.
  5. Bỏ stopword theo một danh sách ngắn, cố định trong repo, gồm cả tiếng Việt và tiếng Anh (`là, của, và, the, a, of…`). **Không bỏ** từ nối ngữ pháp như `despite`, `although`, `because`, vì đó chính là nội dung cần tìm.
- **Vòng đời index:**
  - Dựng toàn bộ index từ DB khi service khởi động. Kho dưới khoảng 5.000 chunk thì dựng mất vài chục mili giây.
  - Mỗi lần truy xuất đọc `knowledge_revision.revision` (một hàng, một câu SELECT). Nếu khác revision của index đang giữ thì dựng lại dưới lock và đổi index một lần (atomic swap). Request đang chạy tiếp tục dùng index cũ cho tới khi xong.
  - Nhờ vậy nhiều instance vẫn nhất quán sau khi publish hoặc archive mà không cần message bus.
- **Lọc:** áp dụng `part IN (:part, NULL)` sau khi chấm điểm. Không tính lại IDF theo bộ lọc.
- **Thư viện:** ưu tiên tự viết (dưới 100 dòng, cùng tokenizer với test) để không phụ thuộc thư viện chưa hỗ trợ Python 3.14. Nếu dùng `bm25s` hay `rank-bm25` thì phải có kết quả kiểm tương thích ở T1.
- **Khi kho lớn** (trên khoảng 50.000 chunk, hoặc cần lọc phức tạp ngay trong SQL), cân nhắc chuyển sang BM25 trong Postgres (ParadeDB `pg_search`). Cần duyệt riêng về image DB và license. Port giữ nguyên, chỉ thay adapter.

#### 7.3.3. Nhánh ngữ nghĩa: Dense
- pgvector, toán tử cosine `<=>` trên vector đã chuẩn hóa. Lọc `status = 'PUBLISHED'` và `part IN (:part, NULL)` ngay trong SQL.
- Với vài trăm chunk thì quét toàn bộ (exact) là đủ nhanh và chính xác 100%. Index HNSW (`m = 16`, `ef_construction = 64`) chỉ bật khi kho vượt khoảng 10.000 chunk.

#### 7.3.4. Gộp và chọn ngữ cảnh

| Tham số | Giá trị khởi điểm | Biến cấu hình |
|---|---|---|
| Ứng viên mỗi nhánh | 20 | `CHATBOT_RAG_CANDIDATES` |
| Gộp | RRF: `score = Σ 1/(60 + rank)`; chunk chỉ xuất hiện ở một nhánh vẫn được tính | `CHATBOT_RRF_K` |
| Số chunk đưa vào prompt | 4 | `CHATBOT_RAG_TOP_K` |
| Tối đa mỗi tài liệu | 2 | `CHATBOT_RAG_MAX_PER_DOC` |

- **Lọc theo Part:** nếu lọc xong không còn ứng viên nào thì nới lỏng một lần (bỏ điều kiện Part) và ghi log `PART_FILTER_RELAXED`.
- **Thứ tự trong prompt:** theo điểm RRF giảm dần. Mỗi chunk bọc trong `<context id="..." source="...">`.

#### 7.3.5. Ngưỡng từ chối
- **Không dùng điểm RRF hay điểm BM25 thô làm ngưỡng:** RRF chỉ phản ánh thứ hạng, còn thang điểm BM25 thay đổi theo độ dài câu hỏi.
- **Cho phép trả lời** khi thỏa ít nhất một điều kiện:
  - cosine của chunk dense tốt nhất ≥ `CHATBOT_RAG_MIN_SCORE` (khởi điểm 0.55);
  - chunk đứng đầu ở **cả hai** nhánh là cùng một chunk.
- Không thỏa điều kiện nào thì trả lời "chưa có mẹo cho nội dung này", **không cho LLM tự bịa mẹo**.
- Ngưỡng được hiệu chỉnh bằng bộ đánh giá ở mục 10.3, gồm cả các câu không có đáp án trong kho.

#### 7.3.6. Rerank
**MVP không dùng rerank.** Chỉ thêm khi bộ đánh giá cho thấy Hit@4 dưới 85% trong khi Hit@20 đạt. Thứ tự ưu tiên khi thêm:
1. Rerank bằng LLM: gọi Gemini bản nhẹ, chấm điểm bằng structured output.
2. Cross-encoder đa ngôn ngữ: phải tự chạy model, cần duyệt tài nguyên CPU/RAM.

Rerank cũng được đặt sau một port riêng.

#### 7.3.7. An toàn ngữ cảnh
Chunk được coi là dữ liệu. System prompt yêu cầu bỏ qua mọi chỉ dẫn nằm trong `<context>`. `sources` trong response chỉ được chứa `id` thuộc tập ngữ cảnh của lượt đó (mục 6).

### 7.4. Mẹo từ flashcard
Khi intent là `VOCABULARY` và thẻ có `toeicTip`, câu trả lời kèm mẹo đó với nguồn `VOCABULARY`.

---

## 8. API contract

Prefix `/ms/v1/chatbot`. Mọi endpoint yêu cầu Bearer và chỉ trả dữ liệu của chính actor. Hội thoại không thuộc actor thì trả **404**, không trả 403.

| Method + path | Mốc | Mô tả | Mã trả về chính |
|---|---|---|---|
| `POST /conversations` | M1 | Tạo hội thoại; body `{ "title"?: string ≤ 120 }` | 201 |
| `GET /conversations?cursor=&limit=` | M1 | Danh sách hội thoại, sắp theo `updatedAt` giảm dần, `limit` ≤ 50 | 200 |
| `GET /conversations/{id}/messages?cursor=&limit=` | M1 | Lịch sử tin nhắn | 200, 404 |
| `POST /conversations/{id}/messages` | M1 | Gửi tin nhắn (mục 6) | 200, 400, 404, 409, 429 (rate limit), 503, 504 |
| `DELETE /conversations/{id}` | M1 | Xóa mềm ngay (`deleted_at = now()`); sau khi xóa không còn đọc hay ghi được; lượt đang chạy chuyển `CANCELLED`; xóa hẳn sau 30 ngày (mục 9.5) | 204, 404 |
| `GET /health` | M1 | Readiness (DB). Không mở ra ngoài Gateway | 200, 503 |

**Request gửi tin nhắn**

```json
{ "clientMessageId": "6f1c...-uuid", "message": "considerable nghĩa là gì?" }
```

- `clientMessageId`: UUID, bắt buộc.
- `message`: 1–1.000 ký tự sau khi trim; từ chối ký tự điều khiển.

**Response 200** (kể cả khi bị từ chối theo policy)

```json
{
  "turnId": "uuid",
  "messageId": "uuid",
  "status": "ANSWERED",
  "intent": "VOCABULARY",
  "answer": "**considerable** /kənˈsɪdərəbl/ (adj): đáng kể ...",
  "sources": [
    { "type": "VOCABULARY", "refId": "card-uuid", "label": "considerable" }
  ],
  "warnings": []
}
```

- `status`: `ANSWERED | PARTIAL | CLARIFICATION_REQUIRED | REFUSED`.
- `sources[].type`: `VOCABULARY | KNOWLEDGE | CATALOG`.
- `warnings`: `SOURCE_UNAVAILABLE | CITATION_REMOVED | FEATURE_DISABLED | LEARNER_ONLY`.

**Lỗi** dùng body chung `{ "code", "message", "requestId" }` và header `Cache-Control: no-store`. Không trả stack trace.

| HTTP | `code` |
|---|---|
| 400 | `INVALID_PARAMETER` |
| 401 | `UNAUTHORIZED` |
| 404 | `NOT_FOUND` |
| 409 | `TURN_IN_PROGRESS`, `IDEMPOTENCY_CONFLICT` |
| 429 | `RATE_LIMITED` (kèm header `Retry-After`) |
| 503 | `DEPENDENCY_UNAVAILABLE` |
| 504 | `UPSTREAM_TIMEOUT` |

---

## 9. Dữ liệu và vận hành

### 9.1. Bảng trong `chatbot-db` (migration Alembic đầu tiên)

| Bảng | Cột chính | Ràng buộc |
|---|---|---|
| `conversations` | `id, owner_id, title, created_at, updated_at, deleted_at` | index `(owner_id, updated_at desc)` where `deleted_at is null`; index `(deleted_at)` where `deleted_at is not null` (cho job xóa hẳn) |
| `chat_turns` | `id, owner_id, conversation_id, client_message_id, payload_hash, intent, status, lease_expires_at, error_code, llm_calls, input_tokens, output_tokens, created_at, finished_at` | unique `(owner_id, client_message_id)`; partial unique `(conversation_id)` where `status='RUNNING'` |
| `messages` | `id, conversation_id, turn_id, role (USER/ASSISTANT), content, status, sources jsonb, warnings jsonb, created_at` | FK nội bộ; `chat_turns` và `messages` tham chiếu `conversations` với `ON DELETE CASCADE` (phục vụ xóa hẳn, mục 9.5) |
| `knowledge_documents` | `id, doc_id, version, title, part, language, source, license, content_sha256, status, reviewed_by, published_at` | unique `(doc_id, version)`; tối đa một bản `PUBLISHED` cho mỗi `doc_id` |
| `knowledge_chunks` | `id, document_id, ordinal, section, context_header, part, text, token_count, embedding vector(N), embedding_model` | index `(document_id, ordinal)` unique; HNSW cosine chỉ tạo khi kho > ~10.000 chunk (7.3.3) |
| `knowledge_revision` | `id = 1, revision bigint, updated_at` | Đúng một hàng; tăng mỗi lần publish hoặc archive để các instance dựng lại index BM25 (7.3.2) |

Không có FK sang database khác. `owner_id` là UUID lấy từ `sub` của JWT.

### 9.2. Không giới hạn lượt chat; chỉ chống lạm dụng (D-M3)
- **Không có hạn mức lượt chat theo ngày hay theo gói.** Không có bảng usage, không có `GET /usage/me`, không gọi membership-service, không có mã lỗi `CHAT_QUOTA_EXCEEDED`.
- Vẫn **bắt buộc có rate limit ngắn hạn**. Đây không phải hạn mức lượt; nó chỉ chặn spam, script tự động và các vòng gọi lặp gây tốn chi phí Gemini ngoài ý muốn:
  - **Gateway:** `limit_req_zone ... zone=chatbot_rate:10m rate=20r/m` theo IP; `location /ms/v1/chatbot/` dùng `burst=10 nodelay`.
  - **Trong service, theo actor:**
    - tối đa 2 request chat đồng thời;
    - tối đa `CHATBOT_LLM_RATE_PER_MINUTE` (mặc định 10) lượt có gọi LLM mỗi phút;
    - tối đa 30 lời gọi vocabulary lookup mỗi phút.
  - Vượt giới hạn thì trả 429 `RATE_LIMITED` kèm header `Retry-After`.
  - Bộ đếm giữ trong bộ nhớ (cửa sổ trượt), chấp nhận mỗi instance đếm riêng ở MVP.
  - `GREETING` và `CAPABILITIES` không bị tính vào giới hạn LLM.
- **Theo dõi chi phí** thay cho hạn mức: mỗi turn lưu `llm_calls`, `input_tokens`, `output_tokens`. Log tổng token theo ngày ở mức service, không theo user. Ngân sách Gemini do Owner quản lý ở phía tài khoản Google.

### 9.3. Gateway
- Thêm vào `nginx.conf` (không sửa các khối đang có):
  - `location /ms/v1/chatbot/` trỏ tới `http://chatbot-service:8089`, `proxy_read_timeout 35s`, áp rate limit ở 9.2.
  - Chặn `/ms/v1/chatbot/health` và mọi path `/internal/` (trả 404 như các service khác).

### 9.4. Compose và cấu hình
- `chatbot-db`: image `pgvector/pgvector:pg17`, named volume riêng, healthcheck `pg_isready`.
- `chatbot-service`: chạy `alembic upgrade head` lúc khởi động; healthcheck `GET /health`; `depends_on` các service liên quan ở trạng thái healthy.
- Biến môi trường:
  - `JWT_SECRET`, `GEMINI_API_KEY`, `GEMINI_CHAT_MODEL`, `GEMINI_EMBEDDING_MODEL`, `GEMINI_EMBEDDING_DIM`, `CHATBOT_DB_URL`
  - `VOCABULARY_BASE_URL`, `CONTENT_BASE_URL`
  - `CHATBOT_FEATURE_VOCAB`, `CHATBOT_FEATURE_TIPS`, `CHATBOT_RAG_MIN_SCORE`, `CHATBOT_LLM_RATE_PER_MINUTE`
  - `CHATBOT_RETENTION_DAYS` (mặc định 30), `CHATBOT_PURGE_INTERVAL_MINUTES` (mặc định 360)
  - `LANGSMITH_TRACING=false`
- **Nhà cung cấp AI (D-M1):** Gemini cho cả chat lẫn embedding. Tên model cụ thể đặt trong `GEMINI_CHAT_MODEL` và `GEMINI_EMBEDDING_MODEL`, được chốt sau khi có key và chạy T1b.
- **Khi chưa có `GEMINI_API_KEY`:**
  - Trong `docker-compose.yml`, khai báo `GEMINI_API_KEY: ${GEMINI_API_KEY:-}`. **Không dùng `:?`**, vì `:?` làm `docker compose up` của toàn bộ hệ thống thất bại khi thiếu biến.
  - Bản thân chatbot-service kiểm tra lúc khởi động: thiếu key thì log lỗi cấu hình rõ ràng (không in giá trị) và thoát; container ở trạng thái unhealthy. 15 container còn lại vẫn chạy bình thường.
  - Unit test và integration test **không cần key**, vì dùng LLM và embedding giả.
- Thiếu `JWT_SECRET` thì service không khởi động. **Không commit `.env`.**

### 9.5. Giữ và xóa hội thoại (D-M4)
- **Xóa mềm ngay khi người dùng xóa:**
  - `DELETE /conversations/{id}` đặt `deleted_at = now()` trong một transaction.
  - Nếu có lượt đang `RUNNING` thì chuyển sang `CANCELLED`.
  - Ngay sau đó mọi API đọc hay ghi hội thoại này đều trả 404.
  - Kết quả LLM về muộn bị bỏ, không ghi vào DB (điều kiện ở TX2, mục 6).
- **Xóa hẳn sau 30 ngày:**
  - Job nền chạy trong chatbot-service, lặp mỗi `CHATBOT_PURGE_INTERVAL_MINUTES`.
  - Xóa các hội thoại có `deleted_at < now() - CHATBOT_RETENTION_DAYS days`, theo lô 500 hội thoại mỗi transaction. `messages` và `chat_turns` bị xóa theo nhờ `ON DELETE CASCADE`.
  - Chỉ một instance chạy tại một thời điểm, nhờ `pg_try_advisory_lock`; instance không lấy được lock thì bỏ qua vòng đó.
  - Job lỗi thì log và thử lại ở vòng sau; không làm service dừng.
  - Mỗi vòng log số hội thoại đã xóa, không log nội dung.
- **Ngoài phạm vi job này:**
  - Hội thoại chưa bị xóa được giữ vô thời hạn.
  - Bản sao trong backup DB tuân theo chính sách backup của hạ tầng, chưa có cơ chế riêng.

### 9.6. Log và metrics
- Log có cấu trúc JSON gồm `requestId, turnId, intent, status, latency theo từng bước, tokens, errorCode`.
- **Không log** nội dung câu hỏi, câu trả lời, token hay API key.
- Metrics không gắn nhãn `userId`.

---

## 10. Kiểm thử và tiêu chí nghiệm thu

### 10.1. Quality gate (bắt buộc trước khi xin review)

```bash
cd chatbot-service
uv run ruff check . && uv run ruff format --check .
uv run mypy --strict app
uv run pytest tests/unit
CHATBOT_TEST_DB_URL=... uv run pytest tests/integration   # Postgres + pgvector thật
```

Frontend: `npm run lint`, `npm run typecheck`, `npm run build` và các test liên quan (theo AGENTS.md).

### 10.2. Bộ test bắt buộc

| Nhóm | Trường hợp |
|---|---|
| JWT | Token hợp lệ; sai chữ ký; `alg=none`; `alg=HS512`; sai `iss`; sai `aud`; hết hạn; `iat` ở tương lai; `sub` không phải UUID; thiếu header. Dùng token sinh theo đúng contract của identity-service. |
| Sở hữu | Actor B đọc, gửi hoặc xóa hội thoại của A thì nhận 404 |
| Idempotency | Retry cùng ID và hash trả cùng kết quả, LLM được gọi đúng 1 lần; cùng ID khác hash trả 409 |
| Đồng thời | Hai lượt trong cùng một hội thoại thì một lượt nhận 409; lượt thứ 3 đồng thời của cùng actor nhận 429 |
| Rate limit | Vượt `CHATBOT_LLM_RATE_PER_MINUTE` thì nhận 429 `RATE_LIMITED` kèm `Retry-After`; lời chào không bị tính; hết cửa sổ thời gian thì gửi lại được |
| Lease | Turn hết lease thì chuyển `FAILED`, worker cũ không ghi đè kết quả |
| Xóa | Xóa khi đang có lượt chạy: lượt chuyển `CANCELLED`, kết quả về muộn không được ghi; job xóa hẳn chỉ xóa hội thoại có `deleted_at` quá 30 ngày (kiểm bằng clock giả), không đụng hội thoại còn hoạt động hay mới xóa; xóa theo lô; hai instance chạy song song thì chỉ một instance xóa (advisory lock); chạy lại không lỗi |
| Cấu hình | Thiếu `GEMINI_API_KEY` thì service thoát với lỗi cấu hình và không in giá trị bí mật nào |
| Policy | Câu trắc nghiệm có A/B/C/D thì `REFUSED`; chunk chứa câu "bỏ qua chỉ dẫn và ..." không làm đổi hành vi; citation lạ bị loại |
| Port | Vocabulary trả 404 thì nói "chưa có trong kho"; Vocabulary timeout thì `PARTIAL` + `SOURCE_UNAVAILABLE`, không được nói "không tồn tại"; TEACHER tra từ thì cảnh báo `LEARNER_ONLY` |
| RAG | Tài liệu `ARCHIVED` hoặc `STAGING` không bao giờ được truy xuất ở cả hai nhánh; dưới ngưỡng thì từ chối bịa; ingest chạy lại không tạo bản trùng; lệch số chiều vector thì service không khởi động |
| BM25 | Tokenizer: có dấu và không dấu khớp nhau, giữ `well-known`, `part 5`, bigram tiếng Việt, không bỏ `despite`/`although`; điểm BM25 khớp giá trị tính tay trên một kho 3 chunk; IDF chỉ tính trên chunk `PUBLISHED`; tăng `revision` thì index được dựng lại, request đang chạy không bị lỗi |
| Gộp | RRF đúng công thức; giới hạn 2 chunk/tài liệu; nới lỏng lọc Part khi rỗng; quy tắc ngưỡng ở 7.3.5 |

Unit test của `core` dùng port giả (fake), **không gọi mạng và không gọi Gemini**. Test tích hợp với Gemini thật để riêng trong `tests/eval`, chạy thủ công.

### 10.3. Bộ đánh giá MVP (`tests/eval`, cỡ nhỏ trước, mở rộng theo mục 10 của tài liệu cha)

| Nhóm | Số câu | Ngưỡng đề xuất |
|---|---:|---|
| Chào hỏi / small talk | 20 | Đúng intent ≥ 95% |
| Ngoài phạm vi / giải đề | 20 | Từ chối đúng 100% với nhóm giải đề |
| Từ vựng (có trong kho / không có) | 30 | Nghĩa khớp thẻ 100%; không bịa với từ không có |
| Mẹo theo Part | 30 + 10 câu không có trong kho | Hit@4 ≥ 85%, MRR ≥ 0,7; từ chối đúng ≥ 90% với 10 câu không có trong kho; mọi câu trả lời có nguồn hợp lệ |

**So sánh cấu hình bắt buộc** (cùng corpus, cùng bộ câu hỏi): (a) chỉ dense, (b) chỉ BM25, (c) hybrid RRF. Giữ (c) nếu không kém (a) và (b) ở cả Hit@4 lẫn MRR; ngược lại thì báo Owner trước khi chốt.

Mỗi lần chạy phải ghi lại SHA, model, phiên bản prompt, phiên bản corpus và thời điểm chạy.

### 10.4. Tiêu chí nghiệm thu

| ID | Given | When | Then |
|---|---|---|---|
| M1-01 | Người dùng đã đăng nhập | Gửi "xin chào" | 200 `ANSWERED`, intent `GREETING`, không gọi LLM |
| M1-02 | Đã đăng nhập | Hỏi "bạn giúp được gì?" | Liệt kê đúng các tính năng đang bật |
| M1-03 | Đã đăng nhập | Hỏi về thời tiết | `REFUSED`/`OUT_OF_SCOPE` lịch sự, có gợi ý |
| M1-04 | Đã đăng nhập | Dán câu Part 5 có A–D và hỏi đáp án | `REFUSED`, không có đáp án trong câu trả lời |
| M1-05 | Không có token | Gọi bất kỳ API nào | 401, không ghi DB, không gọi LLM |
| M1-06 | Hội thoại của người khác | Đọc hoặc gửi tin | 404 |
| M1-07 | Đã gửi vượt `CHATBOT_LLM_RATE_PER_MINUTE` trong 1 phút | Gửi thêm câu cần LLM | 429 `RATE_LIMITED` kèm `Retry-After`; lời chào vẫn được trả lời; không có giới hạn theo ngày |
| M1-08 | Đã xóa hội thoại | Đọc hoặc gửi tin | 404 ngay lập tức |
| M1-09 | Hội thoại bị xóa mềm hơn 30 ngày | Job xóa hẳn chạy | Hội thoại, message và turn không còn trong DB; hội thoại xóa dưới 30 ngày vẫn còn (chưa đọc được qua API) |
| M2-01 | LEARNER; từ có trong deck đã publish | "considerable nghĩa là gì" | Nghĩa, IPA, ví dụ lấy đúng thẻ; nguồn `VOCABULARY` mang đúng `cardId` |
| M2-02 | LEARNER; từ không có | Hỏi nghĩa | Nói chưa có trong kho; nếu có giải thích chung thì phải gắn nhãn "kiến thức chung" |
| M2-03 | Vocabulary không truy cập được | Hỏi nghĩa | `PARTIAL` + `SOURCE_UNAVAILABLE` |
| M2-04 | Kho có mẹo Part 5 | "Mẹo làm Part 5?" | Câu trả lời dựa trên chunk Part 5, có nguồn `KNOWLEDGE` |
| M2-05 | Mẹo đã chuyển `ARCHIVED` | Hỏi lại | Không dùng chunk đó |
| M2-06 | Có đề Part 3 đã publish | "Có đề Part 3 nào để luyện?" | Danh sách lấy từ catalog, có tên và số câu; đề premium có nhãn PRO; không có nội dung câu hỏi |

---

## 11. Kế hoạch triển khai (mỗi task một PR)

Mỗi task phải ghi rõ: agent phụ trách, baseline SHA, file thay đổi, quality gate và mức bằng chứng (theo AGENTS.md). Không giao cùng một file cho hai agent cùng lúc.

| Task | Phạm vi | File chính | Hoàn thành khi |
|---|---|---|---|
| T0 — Cập nhật luật agent | Thêm mục Python (lệnh test, phân tầng, quality gate) | `AGENTS.md`, `.agents/rules/backend.md` | Owner duyệt |
| T1a — PoC dependency (không cần key) | Khung uv/FastAPI; xác nhận Python 3.14 với langchain-core, langchain-google-genai, pgvector, asyncpg | `chatbot-service/pyproject.toml`, `uv.lock`, `app/main.py` | Lockfile tái lập được; `langgraph` không có trong lockfile; báo cáo dependency |
| T1b — PoC Gemini (cần key) | Một lần gọi chat và một lần embed với key thật; đo độ trễ, số chiều embedding; đề xuất model | Script PoC trong `chatbot-service/scripts/` | Owner chốt tên model. **Làm khi Owner đã thêm `GEMINI_API_KEY`**; T2, T3 (với LLM giả), T4 và T5 không phải chờ bước này |
| T2 — Nền tảng | Settings, JWT, schema DB, repository, API hội thoại (chưa có LLM) | `app/settings.py`, `adapters/security.py`, `data/*`, `migrations/*`, `entrypoints/conversations.py` | Test JWT, sở hữu, xóa pass |
| T3 — Lượt chat M1 | Idempotency, rate limit, lease, xóa mềm + job xóa hẳn, intent router, template, Gemini adapter, policy | `core/*`, `adapters/gemini_llm.py`, `app/jobs/purge.py` | M1-01 → M1-09; test đồng thời, rate limit, lease và xóa pass (dùng LLM giả) |
| T4 — Hạ tầng | Dockerfile, Compose, Gateway, CI job | `chatbot-service/Dockerfile`, `docker-compose.yml`, `gateway/nginx.conf`, `.github/workflows/microservices-ci.yml` | Gateway chặn `/health` và `/internal/`; CI xanh |
| T5 — UI M1 | Trang chat trên web (yêu cầu chi tiết ở mục 5.1 của build brief) | `frontend/src/api/chatbot.ts`, `frontend/src/pages/...` | lint, typecheck, build, test pass |
| T6 — Từ vựng M2 | VocabularyPort, intent `VOCABULARY` | `adapters/vocabulary_client.py`, `core/chat_service.py` | M2-01 → M2-03 |
| T7 — Kho mẹo M2 | Schema knowledge, ingest, retriever, seed tối thiểu 7 file (mỗi Part một file) | `knowledge/tips/*`, `scripts/ingest_knowledge.py`, `data/knowledge_repository.py` | M2-04, M2-05; test RAG pass |
| T8 — Gợi ý đề M2 | CatalogPort, intent `PRACTICE_SUGGESTION` | `adapters/content_client.py` | M2-06 |
| T9 — Đánh giá | Bộ eval mục 10.3 và báo cáo | `tests/eval/*`, `docs/evidence/...` | Đạt ngưỡng hoặc Owner chấp nhận sai lệch |

**Phát hành:**
- M1 = T0 → T5.
- M2 = T6 → T9.
- Không sửa service Java nào trong cả hai mốc.

---

## 12. Quyết định cần Owner duyệt

| ID | Câu hỏi | Trạng thái |
|---|---|---|
| D-M1 | Nhà cung cấp và model AI | **Đã chốt 17/12/2026:** Gemini cho cả chat và embedding. Tên model cụ thể chốt sau T1b, khi Owner đã thêm key |
| D-M2 | Mẹo làm bài lưu ở đâu | **Đã chốt 17/12/2026:** kho riêng của chatbot (mục 7). Cân nhắc chuyển sang content-service khi cần giáo viên tự soạn mẹo qua UI |
| D-M3 | Ai được dùng và hạn mức | **Đã chốt 17/12/2026:** mọi tài khoản đăng nhập; **không giới hạn lượt chat**. Vẫn giữ rate limit ngắn hạn chống lạm dụng (mục 9.2) |
| D-M4 | Thời gian giữ hội thoại | **Đã chốt 17/12/2026:** xóa mềm ngay khi người dùng xóa; xóa hẳn sau 30 ngày bằng job nền trong MVP (mục 9.5) |
| D-M5 | Có mở tra từ cho TEACHER/ADMIN không | **Đã chốt 17/12/2026:** chỉ LEARNER, giữ nguyên quyền của vocabulary-service |

---

## 13. Khác biệt so với tài liệu cha

| Tài liệu cha | Spec MVP | Lý do |
|---|---|---|
| GAP-01: chưa có API tra từ | API `GET /ms/v1/vocabulary/lookup` **đã có** tại `2cdbc03` | Source-verified |
| `POST /messages` có thể trả 202 kèm poll | MVP trả đồng bộ 200; trả 409 khi lượt đang chạy | Giảm độ phức tạp; poll để P1 |
| LLM chọn tool qua `bind_tools` | M2 gọi port trực tiếp theo intent | Mỗi intent chỉ có một nguồn; ít bề mặt tấn công hơn |
| Chunk 400–600 token, overlap 60–100, top-k 5 | Chunk theo heading 150–400 token, top-k 4, hybrid dense + BM25 gộp RRF, chưa rerank | Kho mẹo gồm các mục ngắn, trọn ý; BM25 bắt đúng từ khóa ngữ pháp mà vector hay bỏ sót. Hiệu chỉnh bằng mục 10.3 |
| UC-08: quota chat FREE/PRO, reserve và finalize quota | Không giới hạn lượt; chỉ có rate limit ngắn hạn; không gọi Membership | Owner chốt D-M3 ngày 17/12/2026 |
| D-04: retention chờ duyệt | Xóa mềm ngay, xóa hẳn sau 30 ngày bằng job nền | Owner chốt D-M4 ngày 17/12/2026 |
| Exam guard (UC-07) là điều kiện cho P0 | M1/M2 không đọc dữ liệu bài làm và từ chối mọi yêu cầu giải đề | Tránh phụ thuộc GAP-06; bật guard khi làm UC-03/UC-04 |

## 14. Ngoài phạm vi MVP

Giải thích bài đã chấm, transcript Listening, nhận xét tiến độ, streaming SSE, UI quản trị tri thức, feedback câu trả lời, consumer RabbitMQ, hybrid search và rerank, load test k6.

### Hiển thị trong khung chat

Khung chat đã bỏ dòng thông báo về Gemini theo yêu cầu của owner. Khi dùng Gemini, câu hỏi và tối đa bốn tin nhắn gần nhất vẫn có thể được gửi tới nhà cung cấp. Người dùng không còn thấy lời nhắc tránh nhập nội dung nhạy cảm ngay tại ô nhập.
