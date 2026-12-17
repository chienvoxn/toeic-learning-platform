# Báo cáo KTHDV & KTPM — Bảng bằng chứng thực nghiệm

**Chỉ điền số liệu từ lần chạy có bằng chứng.** [Trạng thái xác minh](VALIDATION_STATUS.md) ghi nguồn kết quả và các phép thử còn thiếu.

## I. KTHDV — Hướng 3

| Tiêu chí | Bằng chứng cần chụp | Kết quả |
|---|---|---|
| 7 independent application services | `docker compose ps`, image/service logs | Đã cấu hình. Chờ ảnh runtime. |
| Independent Gateway | network tab: UI → :8088, nginx routes | Đã cấu hình. Smoke trước đó được báo đạt, chờ log và ảnh. |
| 7 databases | `docker compose exec <db> psql ... \l` | Có cấu hình và migrations riêng. Chờ ảnh hoặc output DB. |
| JWT roles/permissions | Quyền từ `/rbac/me`, HTTP và SQL COUNT theo vai trò | Learner bị từ chối tạo quiz và cấp role. Teacher tạo được quiz, bị từ chối cấp Admin. Admin cấp được Teacher và tạo được quiz. [Log QA-01](evidence/qa01-security-rbac-aa43453.txt) |
| Interaction records reviews + activity | UI screenshot and `interaction_db` rows | Smoke trước đó được báo đạt. Chờ log. |
| Membership FREE vs PRO | FREE trả 403, demo PRO mở được cùng quiz premium | FREE trả 403 với COUNT attempt giữ 0. Sau demo upgrade, PRO trả 200 và COUNT tăng 0 → 1. [Log QA-01](evidence/qa01-security-rbac-aa43453.txt) |
| No cross-database FK | ERD and migrations in each service | Đối chiếu migrations và mô hình sở hữu database. |
| Docker Compose | `docker compose config --quiet` & full stack boot | Config exit 0. Chờ bằng chứng full stack boot. |

### Class diagram for RBAC

```mermaid
classDiagram
 direction TB
 class IdentityUser {
   UUID userId
   String email
   String role
 }
 class UserRole {
   <<table>>
   UUID userId
   String roleCode
 }
 class Role {
   <<table>>
   String code
 }
 class RolePermission {
   <<table>>
   String roleCode
   String permissionCode
 }
 class Permission {
   <<table>>
   String code
 }
 class RbacService {
   +access(userId) Access
   +grant(userId, role)
 }
 class Access {
   <<record>>
   Set~String~ roles
   Set~String~ permissions
 }
 class TokenService {
   +issue(userId, roles, permissions) String
   +require(bearer) Actor
 }
 class Actor {
   UUID userId
   Set~String~ roles
   Set~String~ permissions
   +can(permission) boolean
 }
 IdentityUser "1" -- "0..*" UserRole : identity_user_roles
 Role "1" -- "0..*" UserRole : assigned role
 Role "1" -- "0..*" RolePermission : identity_role_permissions
 Permission "1" -- "0..*" RolePermission : granted permission
 IdentityDirectoryController ..> IdentityUser : credentials
 IdentityDirectoryController --> RbacService : resolves or grants roles
 IdentityDirectoryController --> TokenService : issues token from Access
 RbacService ..> UserRole : reads and writes using JDBC
 RbacService ..> RolePermission : reads using JDBC
 RbacService ..> Access : returns effective permissions
 TokenService ..> Actor : returns verified JWT claims

 class LessonController
 class LessonService
 class AdminListeningController
 class ModerationService
 Actor ..> LessonController : verified JWT claims
 Actor ..> AdminListeningController : verified JWT claims
 LessonController --> LessonService : permission and owner UUID
 AdminListeningController --> ModerationService : authorized admin action
 note for LessonController "Listening V4: listening:private:write for Learner, Teacher and Admin<br/>Catalog authoring requires content:write"
 note for LessonService "Owner required for lesson edits and lifecycle transitions<br/>Catalog transitions also require content:write"
 note for AdminListeningController "Requires rbac:manage"
 note for ModerationService "Admin takedown and restore are separate from owner actions<br/>Moderation writes listening_moderation_log"
```

Các kiểu `<<table>>` biểu diễn cấu trúc SQL. Mỗi hàng gán nối đúng một User và một Role, hoặc đúng một Role và một Permission. Vì mỗi đầu có thể xuất hiện trong nhiều hàng gán, User–Role và Role–Permission đều là quan hệ nhiều–nhiều. `IdentityUser.role` là trường hiển thị cũ. Khi đăng nhập, controller lấy `RbacService.Access` từ DB để phát các tập role và permission trong JWT. `Actor` mang claims đã xác minh khi xử lý request, nên grant mới được phản ánh trong JWT ở lần phát token kế tiếp. [Controller](../identity-service/src/main/java/com/toeic/identity/entrypoints/IdentityDirectoryController.java) · [RbacService](../identity-service/src/main/java/com/toeic/identity/data/jdbc/RbacService.java) · [TokenService](../identity-service/src/main/java/com/toeic/identity/adapters/security/TokenService.java) · [Log QA-01](evidence/qa01-security-rbac-aa43453.txt)

### ERD ownership (seven databases)

Bảy ERD bao phủ toàn bộ bảng nghiệp vụ do migration tạo. Các hình hiển thị cột nghiệp vụ theo migration, gồm PK, FK, UUID tham chiếu, nội dung, trạng thái và thời điểm. Mật khẩu băm, khóa lưu trữ nội bộ và fencing token được lược khỏi hình. Content, Interaction và Vocabulary chia thành hai hình theo nhóm nghiệp vụ. PK và FK đánh dấu khóa thật, UK đánh dấu ràng buộc duy nhất một cột. Các nhóm UNIQUE ghép, index, CHECK và mặc định tra cứu tại migration. Cạnh liền biểu thị FK thuộc PK của bảng con, cạnh đứt biểu thị FK ngoài PK. Tham chiếu xuyên database dùng UUID qua API hoặc event, không có FK xuyên database.

| Database | Nguồn schema tại baseline |
|---|---|
| [identity_db](#identity_db) | [V1–V4](../identity-service/src/main/resources/db/migration) |
| [content_db](#content_db) | [V1–V13](../content-service/src/main/resources/db/migration) |
| [assessment_db](#assessment_db) | [V1–V5](../assessment-service/src/main/resources/db/migration) |
| [interaction_db](#interaction_db) | [V1–V5](../interaction-service/src/main/resources/db/migration) |
| [membership_db](#membership_db) | [V1](../membership-service/src/main/resources/db/migration) |
| [vocabulary_db](#vocabulary_db) | [V1–V6](../vocabulary-service/src/main/resources/db/migration) |
| [chatbot_db](#chatbot_db) | [0001_initial](../chatbot-service/migrations/versions/0001_initial_chatbot_schema.py) |

#### identity_db

```mermaid
---
title: identity_db
---
erDiagram
  direction LR
  identity_users {
    uuid user_id PK
    varchar(255) email UK
    varchar(200) display_name
    timestamptz created_at
    varchar(30) role
  }
  identity_user_roles {
    uuid user_id PK, FK
    varchar(40) role_code PK, FK
  }
  identity_roles {
    varchar(40) code PK
    varchar(200) description
  }
  identity_permissions {
    varchar(80) code PK
    varchar(200) description
  }
  identity_role_permissions {
    varchar(40) role_code PK, FK
    varchar(80) permission_code PK, FK
  }
  identity_users ||--o{ identity_user_roles : user_id
  identity_roles ||--o{ identity_user_roles : role_code
  identity_roles ||--o{ identity_role_permissions : role_code
  identity_permissions ||--o{ identity_role_permissions : permission_code
```


#### content_db

```mermaid
---
title: content_db · Catalog, media registry, provenance and import
---
erDiagram
  direction TB
  learning_resources {
    uuid resource_id PK
    uuid owner_user_id
    varchar(240) title
    text body
    varchar(20) visibility
    integer version
    timestamptz created_at
  }
  toeic_quizzes {
    uuid quiz_id PK
    varchar(255) title
    integer part
    boolean premium
    boolean published
    uuid owner_user_id
    bigint version
  }
  toeic_questions {
    uuid question_id PK
    uuid quiz_id FK
    text prompt
    varchar(255) option_a
    varchar(255) option_b
    varchar(255) option_c
    varchar(255) option_d
    varchar(255) correct_choice
    text explanation
    integer position
    boolean answer_pending
    text passage_text
    varchar(512) audio_url
    varchar(512) image_url
    uuid group_id
  }
  content_sources {
    text source_id PK
    text name
    text kind
    text url
    text revision
    timestamptz retrieved_at
    text license_spdx
    text license_text_sha256
    text attribution
    text approval_ref
    timestamptz approved_at
    text attribution_text
    boolean metadata_recorded
  }
  content_provenance {
    text resource_type
    uuid resource_id
    text source_id FK
    varchar(120) source_item_id
    text content_hash
    text license_spdx
    text attribution
    boolean third_party
    jsonb transforms
    timestamptz agent_check_at
    uuid reviewed_by
    timestamptz reviewed_at
  }
  import_jobs {
    uuid import_id PK
    text kind
    uuid owner_user_id
    text state
    char(64) package_sha256
    bigint package_bytes
    text schema_version
    jsonb report_json
    timestamptz lease_expires_at
    uuid duplicate_of FK
    timestamptz created_at
    timestamptz updated_at
    timestamptz expires_at
    bigint version
    timestamptz dedupe_released_at
  }
  import_job_results {
    uuid import_id PK, FK
    int position PK
    text result_kind
    uuid result_id
    text state
    varchar(255) title
    varchar(32) last_known_status
  }
  import_media_ledger {
    uuid import_id FK
    text ref
    char(64) sha256
    text final_name
    text state
  }
  import_slots {
    int slot_id PK
    uuid import_id FK
  }
  quiz_media {
    uuid media_id PK
    text file_name UK
    uuid uploader_user_id
    text kind
    text declared_mime
    text verified_mime
    char(64) sha256
    bigint size_bytes
    text status
    boolean legacy
    timestamptz created_at
    timestamptz verified_at
  }
  quiz_media_links {
    uuid link_id PK
    uuid media_id FK
    uuid quiz_id
    uuid question_id
    text role
    timestamptz removed_at
  }
  toeic_quizzes ||..o{ toeic_questions : quiz_id
  content_sources ||..o{ content_provenance : source_id
  import_jobs o|..o{ import_jobs : duplicate_of
  import_jobs ||--o{ import_job_results : import_id
  import_jobs ||..o{ import_media_ledger : import_id
  import_jobs o|..o{ import_slots : import_id
  quiz_media ||..o{ quiz_media_links : media_id
```

##### Content Listening

```mermaid
---
title: content_db · Listening
---
erDiagram
  direction LR
  listening_media {
    uuid media_id PK
    uuid owner_user_id
    varchar(12) status
    bigint declared_size_bytes
    bigint size_bytes
    char(64) sha256
    varchar(255) original_name
    boolean faststart
    varchar(24) reject_reason
    timestamptz created_at
    timestamptz updated_at
    timestamptz expires_at
    timestamptz heartbeat_at
    timestamptz deleted_at
    timestamptz purged_at
    integer purge_attempts
    varchar(120) purge_error
  }
  listening_user_usage {
    uuid user_id PK
    integer video_count
    bigint used_bytes
    integer max_videos_override
    bigint max_file_bytes_override
    bigint max_total_bytes_override
    timestamptz updated_at
  }
  listening_lessons {
    uuid lesson_id PK
    uuid owner_user_id
    varchar(8) scope
    varchar(12) status
    varchar(12) status_before_takedown
    varchar(8) source_type
    uuid media_id FK
    char(11) youtube_video_id
    timestamptz youtube_embed_checked_at
    boolean youtube_embeddable
    varchar(24) youtube_embed_reason
    varchar(160) title
    varchar(2000) description
    varchar(24) topic
    varchar(16) level
    uuid linked_quiz_id
    timestamptz rights_confirmed_at
    bigint version
    timestamptz created_at
    timestamptz updated_at
    timestamptz published_at
    timestamptz deleted_at
  }
  listening_transcript_segments {
    uuid lesson_id PK, FK
    integer seq PK
    integer start_ms
    integer end_ms
    varchar(500) text
  }
  listening_moderation_log {
    uuid log_id PK
    uuid actor_user_id
    uuid lesson_id
    uuid target_user_id
    varchar(24) action
    varchar(16) reason_code
    varchar(500) note
    timestamptz created_at
  }
  listening_exercise_questions {
    uuid question_id PK
    uuid lesson_id FK
    integer position
    varchar(500) prompt
    varchar(200) option_a
    varchar(200) option_b
    varchar(200) option_c
    varchar(200) option_d
    char(1) correct_choice
    varchar(1000) explanation
    integer start_ms
    integer end_ms
  }
  listening_media o|..o{ listening_lessons : media_id
  listening_lessons ||--o{ listening_transcript_segments : lesson_id
  listening_lessons ||..o{ listening_exercise_questions : lesson_id
```


#### assessment_db

```mermaid
---
title: assessment_db
---
erDiagram
  direction LR
  attempts {
    uuid attempt_id PK
    uuid user_id
    varchar(20) status
    integer correct_count
    timestamptz created_at
    timestamptz graded_at
    uuid quiz_id
  }
  attempt_questions {
    uuid attempt_id PK, FK
    uuid question_id PK
    text prompt
    varchar(100) correct_choice
    varchar(100) selected_choice
    varchar(255) option_a
    varchar(255) option_b
    varchar(255) option_c
    varchar(255) option_d
    text explanation
    integer position
    text passage_text
    varchar(512) audio_url
    varchar(512) image_url
    uuid group_id
  }
  event_outbox {
    uuid event_id PK
    uuid aggregate_id
    uuid actor_id
    varchar(50) event_type
    boolean published
    timestamptz occurred_at
  }
  daily_attempt_usage {
    uuid user_id PK
    date quota_date PK
    integer used_count
  }
  attempts ||--o{ attempt_questions : attempt_id
```


#### interaction_db

```mermaid
---
title: interaction_db · Reviews, activity and Listening
---
erDiagram
  direction TB
  content_reviews {
    uuid id PK
    uuid user_id
    uuid content_id
    integer stars
    varchar(1000) comment
    timestamptz created_at
    timestamptz updated_at
  }
  learning_activities {
    uuid event_id PK
    uuid user_id
    uuid attempt_id
    varchar(50) kind
    timestamptz recorded_at
  }
  listening_progress {
    uuid user_id PK
    uuid lesson_id PK
    integer last_position_ms
    integer max_position_ms
    boolean completed
    numeric playback_rate
    timestamptz updated_at
  }
  listening_notes {
    uuid note_id PK
    uuid user_id
    uuid lesson_id
    integer position_ms
    varchar(2000) body
    bigint version
    timestamptz created_at
    timestamptz updated_at
  }
  listening_exercise_attempts {
    uuid attempt_id PK
    uuid user_id
    uuid lesson_id
    bigint lesson_version
    varchar(160) lesson_title
    varchar(24) lesson_topic
    varchar(16) lesson_level
    varchar(12) status
    integer total_questions
    integer correct_count
    timestamptz started_at
    timestamptz expires_at
    timestamptz submitted_at
  }
  listening_exercise_answers {
    uuid attempt_id PK, FK
    integer position PK
    uuid question_id
    varchar(500) prompt
    varchar(200) option_a
    varchar(200) option_b
    varchar(200) option_c
    varchar(200) option_d
    char(1) correct_choice
    varchar(1000) explanation
    integer start_ms
    integer end_ms
    char(1) chosen_choice
    boolean is_correct
  }
  listening_exercise_attempts ||--o{ listening_exercise_answers : attempt_id
```

##### Interaction Gamification

```mermaid
---
title: interaction_db · Gamification
---
erDiagram
  direction TB
  game_processed_events {
    uuid event_id PK
  }
  xp_ledger {
    uuid ledger_id PK
    uuid learner_id
    uuid event_id UK
    text activity_key UK
    varchar(24) source
    integer xp_awarded
    date day_local
    timestamptz occurred_at
    timestamptz awarded_at
  }
  daily_xp {
    uuid learner_id PK
    date day_local PK
    varchar(24) source PK
    integer xp
  }
  learner_active_day {
    uuid learner_id PK
    date day_local PK
  }
  learner_game_state {
    uuid learner_id PK
    bigint total_xp
    integer level
    integer current_streak
    integer longest_streak
    date last_active_day
    integer daily_goal_xp
    bigint version
    timestamptz updated_at
  }
  learner_badge {
    uuid learner_id PK
    varchar(32) badge_code PK
    timestamptz awarded_at
  }
  daily_goal_award {
    uuid learner_id PK
    date day_local PK
    timestamptz awarded_at
  }
```


#### membership_db

```mermaid
---
title: membership_db
---
erDiagram
  direction LR
  membership_plans {
    varchar(32) code PK
    varchar(100) display_name
    integer max_practice_per_day
  }
  user_memberships {
    uuid id PK
    uuid user_id UK
    varchar(32) plan_code FK
    varchar(20) status
    timestamptz updated_at
  }
  membership_plans ||..o{ user_memberships : plan_code
```


#### vocabulary_db

```mermaid
---
title: vocabulary_db · Catalog
---
erDiagram
  direction LR
  decks {
    uuid deck_id PK
    varchar(80) slug UK
    varchar(160) title
    varchar(500) description
    varchar(40) category
    varchar(10) cefr_level
    boolean published
    integer display_order
    timestamptz created_at
    uuid owner_id
    varchar(10) visibility
    varchar(16) status
    bigint version
    int content_version
    timestamptz updated_at
    varchar(64) license
    varchar(300) author_attribution
    varchar(500) source_note
    timestamptz rights_confirmed_at
    uuid rights_confirmed_by
    timestamptz deleted_at
    timestamptz removed_at
    uuid removed_by
    varchar(32) removed_reason_code
    varchar(500) removed_note
    varchar(10) removed_prev_visibility
    uuid copied_from_deck_id
    uuid source_owner_id
    varchar(64) source_license
    varchar(300) source_attribution
    int source_revision
    timestamptz copied_at
  }
  flashcards {
    uuid card_id PK
    uuid deck_id FK
    integer position
    varchar(120) english_word
    varchar(120) ipa
    varchar(32) part_of_speech
    varchar(300) vietnamese_meaning
    varchar(500) example_sentence_en
    varchar(500) example_sentence_vi
    varchar(400) toeic_tip
    timestamptz created_at
    timestamptz deleted_at
    int content_version
    timestamptz updated_at
    uuid copied_from_card_id
  }
  deck_audit {
    bigint audit_id PK
    uuid deck_id FK
    uuid actor_id
    varchar(16) actor_role
    varchar(24) action
    varchar(16) from_status
    varchar(10) from_visibility
    varchar(16) to_status
    varchar(10) to_visibility
    varchar(32) reason_code
    varchar(500) note
    timestamptz at
  }
  decks ||..o{ flashcards : deck_id
  decks ||..o{ deck_audit : deck_id
```

##### Vocabulary Study and Saved Cards

Hai bảng decks và flashcards lặp lại PK để thể hiện các FK nội bộ dẫn tới danh mục. Các cột đầy đủ của hai bảng nằm ở hình Vocabulary Catalog.

```mermaid
---
title: vocabulary_db · Study and saved cards
---
erDiagram
  direction LR
  decks {
    uuid deck_id PK
  }
  flashcards {
    uuid card_id PK
  }
  learner_card_progress {
    uuid progress_id PK
    uuid learner_id
    uuid card_id FK
    varchar(20) state
    numeric ease_factor
    integer interval_days
    integer repetitions
    integer learning_step
    timestamptz due_at
    timestamptz last_reviewed_at
    integer review_count
    integer lapse_count
    varchar(10) last_rating
    bigint version
  }
  review_logs {
    uuid review_id PK
    uuid request_id
    uuid learner_id
    uuid card_id FK
    uuid deck_id FK
    varchar(10) rating
    smallint quality
    varchar(20) prev_state
    varchar(20) new_state
    integer prev_interval_days
    integer new_interval_days
    bigint interval_duration_seconds
    numeric prev_ease_factor
    numeric new_ease_factor
    integer repetitions
    integer learning_step
    integer lapse_count
    timestamptz due_at
    timestamptz reviewed_at
    bigint version
    varchar(32) algorithm_version
  }
  outbox_events {
    uuid event_id PK
    text aggregate_type
    uuid aggregate_id
    text event_type
    text routing_key
    jsonb payload
    timestamptz occurred_at
    timestamptz created_at
    timestamptz published_at
    int attempts
    timestamptz next_attempt_at
    text last_error
  }
  learner_saved_decks {
    uuid learner_id PK
    uuid deck_id UK
  }
  learner_saved_cards {
    uuid learner_id PK, FK
    uuid card_id PK, FK
    timestamptz saved_at
  }
  flashcards ||..o{ learner_card_progress : card_id
  flashcards ||..o{ review_logs : card_id
  decks ||..o{ review_logs : deck_id
  learner_saved_decks ||--o{ learner_saved_cards : learner_id
  flashcards ||--o{ learner_saved_cards : card_id
```


#### chatbot_db

```mermaid
---
title: chatbot_db (PostgreSQL + pgvector)
---
erDiagram
  direction LR
  conversations {
    uuid id PK
    uuid owner_id
    varchar title
    timestamptz created_at
    timestamptz updated_at
    timestamptz deleted_at
  }
  chat_turns {
    uuid id PK
    uuid owner_id
    uuid conversation_id FK
    uuid client_message_id
    varchar payload_hash
    varchar intent
    varchar status
    timestamptz lease_expires_at
    varchar error_code
    integer llm_calls
    integer input_tokens
    integer output_tokens
    timestamptz created_at
    timestamptz finished_at
  }
  messages {
    uuid id PK
    uuid conversation_id FK
    uuid turn_id FK
    varchar role
    smallint ordinal
    text content
    varchar status
    varchar intent
    jsonb sources
    jsonb warnings
    timestamptz created_at
  }
  knowledge_documents {
    uuid id PK
    varchar doc_id
    integer version
    varchar title
    smallint part
    varchar language
    varchar source
    varchar license
    varchar content_sha256
    varchar status
    varchar reviewed_by
    timestamptz published_at
  }
  knowledge_chunks {
    uuid id PK
    uuid document_id FK
    integer ordinal
    varchar section
    text context_header
    smallint part
    text text
    integer token_count
    vector(768) embedding
    varchar embedding_model
  }
  knowledge_revision {
    smallint id PK
    bigint revision
    timestamptz updated_at
  }
  conversations ||..o{ chat_turns : conversation_id
  conversations ||..o{ messages : conversation_id
  chat_turns ||..o{ messages : turn_id
  knowledge_documents ||..o{ knowledge_chunks : document_id
```

#### Tham chiếu logic xuyên service

| Database ghi UUID | Database sở hữu định danh |
|---|---|
| Content: owner/uploader của quiz, lesson và media | Identity: người dùng |
| Assessment: attempts.user_id và attempts.quiz_id | Identity: người dùng. Content: quiz |
| Interaction: content_reviews.user_id và content_id | Identity: người dùng. Content: nội dung |
| Interaction: learning_activities.attempt_id | Assessment: attempt |
| Interaction: lesson_id của progress, notes và exercise attempts | Content: lesson |
| Membership: user_memberships.user_id | Identity: người dùng |
| Vocabulary: learner_id của progress, reviews và saved cards | Identity: người dùng |
| Chatbot: conversations.owner_id và chat_turns.owner_id | Identity: người dùng |

Một số liên kết trong cùng database cũng được ứng dụng kiểm tra theo UUID, ví dụ lesson → linked quiz và quiz media link → quiz/question trong Content. Các liên kết đó nằm ngoài tập cạnh FK của ERD. Theo Flyway V5 của Vocabulary, learner_saved_cards.learner_id tham chiếu learner_saved_decks.learner_id và learner_saved_cards.card_id tham chiếu flashcards.card_id. learner_saved_decks.deck_id là UUID UNIQUE, không có FK đến decks.

## II. KTPM — ADD / arc42 / C4

- arc42 1/3/4/5/6/7/9/10 sections are in the [architecture document](EXAM_ARCHITECTURE.md).
- Four six-field scenarios and the supporting modifiability exercise. [Quality attribute scenarios](EXAM_ARCHITECTURE.md#quality-attribute-scenarios) · [ADD traceability](EXAM_ARCHITECTURE.md#add-traceability)
- Seven ADRs, including the Assessment aggregate and persistence ports. [ADR log](ADR_MVP.md)
- C4 L1, L2, L3 and Deployment views are in the architecture file. [QA-03 runtime and recovery](EXAM_ARCHITECTURE.md#qa-03-availability-and-recovery)
- Assessment bounded context, aggregate, invariants and Example Mapping. [Assessment DDD](ASSESSMENT_DDD.md)

### Experiment results (fill after actual tests)

Dùng [bảng QA-01–04 và bộ hình nộp](SUBMISSION_EVIDENCE.md) cho phần kết quả. Mỗi phép thử có timestamp, SHA checkout khi có, ngưỡng, kết quả và giới hạn. [Validation status](VALIDATION_STATUS.md) lưu riêng CI, unit test, smoke và quota.

#### Kế hoạch chạy các phép thử

1. **k6 (QA-04).** Chạy preflight rồi chạy profile 50 VUs theo lệnh PowerShell bên dưới. Đường đọc đo là `GET /ms/v1/contents/quizzes` qua Gateway cục bộ, không cần JWT. Mỗi VU nghỉ 500 ms giữa các lượt. Script yêu cầu HTTP 200, JSON và một danh sách `QuizView` hợp lệ có dữ liệu seed. Tất cả check phải đạt cùng hai ngưỡng p95 < 500 ms và `http_req_failed` < 1%.
2. **Concurrent submit (QA-02).** Chạy [script QA-02](../tests/test_concurrent_submit.py) trên stack Compose đang hoạt động. Mỗi lần chạy đăng ký learner mới, mở một quiz FREE, lưu lựa chọn A và gửi 10 yêu cầu submit cùng JWT qua Gateway. Script ghi HTTP status, độ trễ và điểm của từng request, so sánh các phản hồi theo ID câu hỏi rồi truy vấn PostgreSQL ở chế độ chỉ đọc. Exit `0` khi cả 10 yêu cầu trả cùng kết quả `GRADED`, điểm khớp với snapshot đã lưu và outbox có đúng một sự kiện `AttemptGraded`. Exit `1` khi tiêu chí sai hoặc lỗi thiết lập. Exit `2` khi HTTP đạt nhưng thiếu xác minh DB.
3. **Fault injection (QA-03).** Chạy [quy trình PowerShell](../tests/fault_injection.md) để lưu log mới. Script dùng attempt và event ID riêng, đối chiếu HTTP, outbox, queue và Interaction DB. Lần chạy trên stack Windows tại checkout `f191b7a` quan sát activity qua API sau khoảng 23,64 giây (A) và 35,36 giây (B) tính từ lúc gửi submit. Các số đo này lấy từ timestamp lần polling đầu tiên thấy đúng event qua API. Cả 12 service ban đầu ở trạng thái running khi kết thúc. [Bằng chứng QA-03](evidence/qa03-fault-injection-20261122-134619.txt)

#### Kết quả QA-04 ngày 2026-11-22

| Chỉ số | Kết quả |
|---|---:|
| Requests / throughput | 5,793 / 95.76 req/s |
| p50 / p90 / p95 / p99 | 6.75 / 18.08 / 29.18 / 572.13 ms |
| HTTP request failure rate | 0% (0/5,793) |
| Check failure rate | 0% (0/17,379) |
| k6 exit code | 0 |

Checkout `19aa006`, Windows 11 x64, AMD Ryzen 7 6800H (8 nhân, 16 luồng), RAM 7.19 GiB. Docker Desktop Engine 29.8.2, Compose 5.5.1, Docker báo 16 CPU và 3.43 GiB RAM. k6 v2.4.0 chạy trên cùng máy với Gateway. Preflight 2 VUs trong 5 giây gửi 20 requests với 60/60 checks đạt. Dữ liệu thử gồm hai quiz. p99 là 572.13 ms, cao hơn mốc 500 ms dùng cho p95. [Preflight và cấu hình máy](evidence/qa04-k6-20261122-preflight.txt) · [Summary JSON](evidence/qa04-k6-20261122-summary.json)

Ghi kèm commit, ngày giờ, cấu hình máy, trạng thái Compose và dữ liệu thử đã ẩn JWT hoặc khóa dịch vụ. Log QA-01 ghi timestamp, SHA checkout, HTTP status và SQL COUNT. Tài khoản Admin cần cho phép thử được provision riêng và đăng nhập đã bị vô hiệu hóa sau khi chạy. [Log QA-01](evidence/qa01-security-rbac-aa43453.txt)

#### Chạy lại QA-04 trên Windows

Nếu chưa có k6, chạy `winget install k6 --source winget`, rồi mở PowerShell mới. Từ thư mục gốc repository, xác nhận `docker compose ps` hiển thị Gateway, Content Service và Content DB đang chạy. [Hướng dẫn cài k6](https://grafana.com/docs/k6/latest/set-up/install-k6/)

```powershell
$env:GATEWAY_URL = 'http://127.0.0.1:8088'
$env:K6_NO_USAGE_REPORT = 'true'
$qa04Stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$qa04Preflight = "docs/evidence/qa04-k6-$qa04Stamp-preflight.txt"
$qa04Run = "docs/evidence/qa04-k6-$qa04Stamp-run.txt"
$qa04Summary = "docs/evidence/qa04-k6-$qa04Stamp-summary.json"
k6 run --quiet --no-color --vus 2 --duration 5s tests/load.js 2>&1 |
    Tee-Object -FilePath $qa04Preflight
if ($LASTEXITCODE -ne 0) { throw 'QA-04 preflight failed' }
k6 run --quiet --no-color --vus 50 --duration 60s --summary-export $qa04Summary tests/load.js 2>&1 |
    Tee-Object -FilePath $qa04Run
$qa04Exit = $LASTEXITCODE
"QA-04 k6 exit code: $qa04Exit" | Tee-Object -FilePath $qa04Run -Append
```

#### Lưu bằng chứng QA-02 trên Windows

Tại thư mục gốc repository, mở PowerShell và chạy các lệnh sau khi stack đã sẵn sàng. Nếu stack chưa chạy, khởi động bằng `docker compose up -d --build` trước.

```powershell
$gatewayAddress = docker compose port gateway 8088
if ($LASTEXITCODE -ne 0) { throw 'Gateway Compose chưa sẵn sàng' }
$env:GATEWAY_URL = 'http://' + $gatewayAddress.Trim()
$qa02Log = Join-Path $env:TEMP ('toeic-qa02-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.txt')
"Git HEAD: $(git rev-parse --short HEAD)" | Tee-Object -FilePath $qa02Log
python -B -u tests/test_concurrent_submit.py | Tee-Object -FilePath $qa02Log -Append
$qa02Exit = $LASTEXITCODE
"QA-02 exit code $qa02Exit" | Tee-Object -FilePath $qa02Log -Append
Write-Output "Evidence file $qa02Log"
```

### Suggested screenshot set

Dùng [sơ đồ kết xuất và checklist ảnh demo](SUBMISSION_EVIDENCE.md#sơ-đồ-cho-báo-cáo). Các ảnh màn hình cần chụp trong lần chạy thật. Ghi provenance và chỉ ghi kết quả thực tế quan sát được.

### Final conclusion template

> Trong môi trường [MÁY], ngày [NGÀY], hệ thống chạy [SỐ] container. Kịch bản QA-01 ... [SỐ LIỆU]. Những kịch bản chưa đạt: ... Phân tích nguyên nhân: ... Biện pháp cải tiến: ...

## III. Limitations to disclose in report

This bundle is an integrated **TOEIC MVP**; it does not migrate all original source features. The original project is a Spring Boot modular monolith with mature question bank, assessment, SRS and RAG. All five services have `entrypoints/core/data` layers. Comparison with the instructor-provided boilerplate is pending (K08 PARTIAL). CI, local runtime and historical QA runs have separate provenance in [Validation status](VALIDATION_STATUS.md).
