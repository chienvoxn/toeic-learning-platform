# TOEIC Learning Platform — Microservices MVP Architecture (ADD + arc42 + C4)

> **Historical verification (24/11/2026).** [Code baseline `2e2681e`](https://github.com/chienvoxn/toeic-learning-platform-microservices/commit/2e2681eab644f805f6765bb2969126a641088020) and [CI run #7](https://github.com/chienvoxn/toeic-learning-platform-microservices/actions/runs/45244105920) (6/6 PASS). F-02 PostgreSQL, RabbitMQ and combined fixture groups passed locally on checkout `ff9955b`; their full Maven console logs are not yet archived in Git. [QA-03 A/B evidence on `ff9955b`](evidence/qa03-fault-injection-20261124-011437.txt) is archived in the baseline.

**source-verified at `develop-micro@6d3a216`.** Seven bounded contexts with one PostgreSQL database each. The scope covers the exam demonstration, Listening, imports with provenance, vocabulary study and gamification, and a read-only TOEIC assistant. CI and observations from the demo host have separate provenance. [Validation status](VALIDATION_STATUS.md#def-a-verification-at-6d3a216).

## 1. arc42 — Introduction and goals

**Business goal:** TOEIC learner registers, selects TOEIC content, practices, receives a grade, reviews material and accesses plans. Teacher authors quizzes, imports approved packages and prepares Listening material. Admin manages role grants and moderates content. Learners also study vocabulary and receive XP. Relevant stakeholders: Learner, Teacher, Admin, examiner, maintainer.

**Constraints:** KTHDV Hướng 3: IAM (JWT, roles, permissions), core domain resources, interaction, membership, 4+ deployed core services, API Gateway, database ownership, Docker Compose. KTPM: ADD, arc42, C4 L1/L2/L3, 3+ measurable scenarios, 2+ ADR, runtime & deployment view, k6 and fault injection evidence. Each service uses `entrypoints/core/data` packages and groups technical adapters separately. K08 · chờ Owner for the official instructor boilerplate and confirmation of conformance. K01 · chờ Owner for the original approval of the TOEIC topic.

## 2. arc42 — Architecture constraints and quality goals

### Drivers (ADD)

The table below records the ADD design priority for the MVP. The original QA targets stay attached to their original scenarios. The newer drivers cover moderation, auditable import, asynchronous XP and provider isolation. Authorization and submission consistency come first because they protect write operations and learner data. Availability comes next because grading is the core user journey. Quiz-list latency is the measured read-path goal. Modifiability supports subsequent changes to the persistence boundary.

### Quality Attribute Scenarios

| ID | Source | Stimulus | Environment | Artifact | Response | Response Measure |
|---|---|---|---|---|---|---|
| QA-01 Security | Learner with a valid JWT and without `content:write` | Send a valid quiz creation payload to `POST /ms/v1/contents/quizzes`. | Local Compose stack through Gateway, with no other quiz writes between SQL samples. | Content `QuizController`, JWT verification and `content_db.toeic_quizzes`. | Reject the request before inserting the quiz. | HTTP 403. SQL counts for all quizzes and for the run-specific title are unchanged. |
| QA-02 Submission consistency | Owner of one new attempt, acting through 10 synchronized clients | Clients call `POST /ms/v1/attempts/{id}/submit` at the same time after one answer is saved. | Local Compose stack through Gateway with Assessment and PostgreSQL available. | Assessment submit use case, `attempts` and `event_outbox`. | Serialize grading on the attempt row. Commit the grade and outbox together on the first transition, then return the stored result on repeat submits. | 10/10 HTTP 200 with the same `GRADED` result. SQL confirms the saved score and exactly one `AttemptGraded` outbox row for the attempt. |
| QA-03 Availability | Learner and test operator | Submit a new attempt while the operator stops Interaction (A) or RabbitMQ (B), then restart the stopped dependency. | Local Compose stack, one fault at a time. Assessment and its PostgreSQL remain available. | Assessment submit and outbox, RabbitMQ queue and Interaction activity projection. | Return the grade during the outage. A queues the event while the consumer is down. B retains the pending outbox row until the broker is available. After recovery, record the activity. | HTTP 200 and a persisted grade during both outages. A observes a ready message with zero consumers. B observes `published=false` while RabbitMQ is stopped. Within the 60 s observation window after Compose reports the restarted service running or healthy, the same `eventId` is published and visible in Interaction SQL and its authenticated API. |
| QA-04 Performance | k6 clients | 50 VUs request `GET /ms/v1/contents/quizzes` for 60 s, with 500 ms think time. | Local Compose stack, Gateway on loopback, seeded quiz catalog, no authentication required. | Nginx Gateway, Content list handler, its repositories and `content_db`. | Return the public quiz list as JSON with no answers or explanations. | p95 < 500 ms, `http_req_failed` < 1%, and all HTTP/JSON/payload checks pass. |

The response measures are TOEIC project targets. The QA-03 window comes from the test protocol. The supporting modifiability scenario M-01 is a proposed exercise. A maintainer replaces a persistence adapter behind its existing port on a development branch, the Assessment use case retains its behavior, and the measure is zero changes to `AttemptApplicationService` with its unit tests passing. [QA-03 test protocol](../tests/fault_injection.md)

### ADD traceability

| Driver (design priority) | Quality Attribute Scenario | Tactic | Component | ADR | Test Evidence |
|---|---|---|---|---|---|
| D01 · Security | QA-01 | Verify signed JWT locally and require the authoring permission before a write. Check attempt ownership on reads and writes. | Identity `RbacService` / `TokenService`, Content `QuizController`, Assessment `AttemptApplicationService`. | [ADR-002](ADR_MVP.md#adr-002--jwt-access-tokens-for-identity) | Historical `aa43453`: learner authoring returned 403 and the total quiz count stayed 2 → 2. The log also records role grants and non-owner access checks. [QA-01 log](evidence/qa01-security-rbac-aa43453.txt) |
| D02 · Consistency | QA-02 | Use a pessimistic row lock and one state transition. Commit grade and outbox in the same local transaction. | `AttemptApplicationService`, `Attempt`, `AttemptRepo.lockOwn`, `OutboxStore`, `assessment_db`. | [ADR-006](ADR_MVP.md#adr-006--attempt-as-the-assessment-aggregate-root) · [ADR-003](ADR_MVP.md#adr-003--rabbitmq--transactional-outbox) | Historical log (SHA unrecorded): 10 identical HTTP 200 grades and one SQL outbox row. [QA-02 log](evidence/qa02-concurrent-submit.txt) |
| D03 · Availability | QA-03 A/B | Keep scoring independent of messaging. Poll pending outbox records, use the durable queue and deduplicate activity by event ID. | `OutboxPublisher`, `OutboxRepo`, RabbitMQ, `ActivityConsumer` and `ActivityRepo`. | [ADR-003](ADR_MVP.md#adr-003--rabbitmq--transactional-outbox) | Historical log: grade persisted in each outage. Queue and SQL samples plus the activity API confirm both recovery paths. [QA-03 log](evidence/qa03-fault-injection-20261122-134619.txt) |
| D04 · Quiz-list performance | QA-04 | Keep the public read on the Content service and its own database. Serialize a compact `QuizView`. | Nginx, `QuizController.list`, `QuizRepo` and `QuizQuestionRepo`. | [ADR-001](ADR_MVP.md#adr-001--five-business-services-vs-one-modular-monolith) · [ADR-004](ADR_MVP.md#adr-004--postgresql-per-service) | Historical `19aa006`: 5,793 requests at 95.76 req/s, p95 29.18 ms and zero HTTP or validation failures on the seeded local stack. [k6 summary](evidence/qa04-k6-20261122-summary.json) |
| D05 · Persistence modifiability | M-01 · Proposed adapter replacement | Put persistence calls behind use-case-facing interfaces. | `AttemptStore`, `AttemptQuestionStore`, `OutboxStore` and the `Jpa*Store` implementations. | [ADR-007](ADR_MVP.md#adr-007--persistence-ports-for-assessment-use-cases) | Unit tests exercise orchestration with mocked stores. A real adapter replacement has yet to be measured. [Application tests](../assessment-service/src/test/java/com/toeic/assessment/core/AttemptApplicationServiceTest.java) |
| D06 · Content governance | Verify ownership, publication and source eligibility before exposing material | Keep deck lifecycle and Content source policy explicit | Vocabulary deck core, Content provenance and import | [ADR-010](ADR_MVP.md#adr-010--deck-status-visibility-and-access) · [ADR-011](ADR_MVP.md#adr-011--source-registry-import-provenance-and-media) | DEF-A reports isolated DB and Listening jobs green at `6d3a216`. |
| D07 · Asynchronous rewards | Redelivery of a completed vocabulary review | Deduplicate the XP award and isolate rejected messages | Vocabulary relay, Interaction Game | [ADR-009](ADR_MVP.md#adr-009--vocabulary-outbox-and-idempotent-xp) | DEF-A reports the Vocabulary DB and F02 jobs green at `6d3a216`. Vocabulary DB tests use a pinned Interaction JAR. |
| D08 · Provider isolation | Exercise Chatbot in CI with local AI adapters | Keep LLM and embedding choices behind core ports | Chatbot | [ADR-013](ADR_MVP.md#adr-013--chatbot-persistence-and-ai-provider) | DEF-A reports Chatbot CI green at `6d3a216`. |

Evidence applies to its recorded run. QA-01 records checkout `aa43453`, QA-03 records `f191b7a`, and QA-04 records `19aa006`. The archived QA-02 log records its run time and attempt ID, with no checkout SHA. These results support the decisions above at the respective run conditions.

## 3. arc42 — Context and scope (C4 Level 1)

```mermaid
flowchart LR
  L["Learner"] -->|Practice, Listening, study and XP| S["TOEIC Learning Platform"]
  T["Teacher"] -->|Author quizzes, import packages and prepare lessons| S
  A["Admin"] -->|Grant roles and moderate resources| S
  S -->|LLM and embeddings when configured| P["Gemini provider"]
```

Learner, Teacher and Admin use the React web through Gateway. Learners can also enter the dedicated Expo web experience at `/play/`. Gemini is an optional dependency of Chatbot.

## 4. arc42 — Solution strategy

- Gateway serves the React and Expo builds and proxies public API routes. Each service owns its schema. UUIDs cross service boundaries through HTTP and events.
- Assessment reads the quiz snapshot and entitlement and registers a local attempt. Grading and its outbox commit together. Vocabulary applies the same local transaction pattern to review and its own outbox.
- Content owns source approval, import and Listening assets. Interaction owns progress, exercises and XP. Identity provides the signed roles and permissions that the protected APIs verify locally.
- Chatbot uses its own persistence and provider adapters. Its TOEIC lookups are read-only.

[Architectural decisions](ADR_MVP.md) · [Gateway routes](../gateway/nginx.conf).

## 5. arc42 — Building block view (C4 Level 2)

```mermaid
flowchart TB
  React["React web /"] --> G["Nginx Gateway"]
  Expo["Expo web /play/"] --> G
  Legacy["Legacy web · Vanilla JS source"] -.->|API when served separately| G
  G --> I["Identity · Java"] --> ID[(identity-db)]
  G --> C["Content · Java"] --> CD[(content-db)]
  G --> A["Assessment · Java"] --> AD[(assessment-db)]
  G --> X["Interaction · Java"] --> XD[(interaction-db)]
  G --> M["Membership · Java"] --> MD[(membership-db)]
  G --> V["Vocabulary · Java"] --> VD[(vocabulary-db)]
  G --> B["Chatbot · Python"] --> BD[("chatbot-db · pgvector")]

  XD ~~~ integrations
  subgraph integrations["Service integrations"]
    direction LR
    HTTP["Internal HTTP<br/>Assessment → Content (snapshot)<br/>Assessment → Membership (entitlement)<br/>Interaction → Content (Listening)<br/>Chatbot → Content, Vocabulary (read-only)"]
    Ass["Assessment"] -->|attempt.graded| R["RabbitMQ · toeic.events"]
    Voc["Vocabulary"] -->|review.completed| R
    R -->|Activity / Game queues| Int["Interaction"]
    Bot["Chatbot"] -->|Optional LLM / embeddings| P["Gemini"]
  end
```

The integration panel repeats service names to show the HTTP and event dependencies separately from Gateway routing and database ownership. The Vocabulary routing key is `vocabulary.review.completed`. React and Expo are served by the Gateway image. The legacy Vanilla JS code is maintained in [web/](../web/). The separate databases are defined by [Base Compose](../docker-compose.yml).

### C4 Level 3 — Assessment components

```mermaid
flowchart LR
 GW["Nginx Gateway"] --> HTTP
 subgraph AS[Assessment Service]
  HTTP["AttemptController · REST adapter"] --> APP["AttemptApplicationService · transactions and AttemptView"]
  APP --> DOMAIN["Attempt · AttemptQuestion · AttemptStatus"]
  APP --> EVENT["EventOutbox · mapped integration record"]
  APP --> AUTH["IdentityClient"]
  AUTH --> TOKEN["TokenService · local JWT validation"]
  APP --> CLIENT["QuizClient · HTTP adapter"]
  APP --> QUOTA["DailyAttemptQuota · JdbcTemplate"]
  APP --> AS_PORT["AttemptStore"]
  APP --> QS_PORT["AttemptQuestionStore"]
  APP --> OS_PORT["OutboxStore"]
  AS_JPA["JpaAttemptStore"] -.->|implements| AS_PORT
  QS_JPA["JpaAttemptQuestionStore"] -.->|implements| QS_PORT
  OS_JPA["JpaOutboxStore"] -.->|implements| OS_PORT
  AS_JPA --> AR["AttemptRepo"]
  QS_JPA --> QR["AttemptQuestionRepo"]
  OS_JPA --> OR["OutboxRepo"]
  OR -->|maps| EVENT
  P["OutboxPublisher · scheduled RabbitTemplate send"] --> OR
  MC["MessagingConfig · exchange, queue and binding"]
 end
 CLIENT -->|snapshot| C["Content Service"]
 CLIENT -->|entitlement| M["Membership Service"]
 QUOTA --> DB[(assessment_db)]
 AR --> DB
 QR --> DB
 OR --> DB
 P --> MQ["RabbitMQ · toeic.events"]
 MC -.->|declares topology| MQ
```

The application depends on persistence port interfaces and Spring injects the JPA implementations. `AttemptRepo.lockOwn` supplies the pessimistic write lock. The scheduled publisher reads and updates the outbox directly through `OutboxRepo`. `MessagingConfig` declares the durable exchange, queue and binding. Domain entities retain JPA mappings, and the application still calls the concrete JWT, HTTP and JDBC components shown above. [C4 component-to-package mapping](ASSESSMENT_DDD.md#ánh-xạ-c4-component--java-package--class--responsibility)

<a id="c4-component-to-package-mapping-for-identity-content-membership-and-interaction"></a>

### C4 component-to-package mapping outside Assessment

Each package is relative to `com.toeic.<service>`. The `IdentityApplication`, `ContentApplication`, `MembershipApplication` and `InteractionApplication` bootstrap classes stay at their service roots for Spring component, entity and repository discovery.

| Service | C4 component and responsibility | Java package | Class |
|---|---|---|---|
| Identity | Registration, login, self-service Profile and Admin directory HTTP API | `entrypoints` | `IdentityDirectoryController` |
| Identity | User model and demo account provisioning | `core` | `IdentityUser`, `DemoTeacherProvisioner` |
| Identity | User persistence | `data.persistence` | `IdentityUserRepository` |
| Identity | Paginated account directory, role validation, grants and permission lookups through JDBC | `data.jdbc` | `RbacService` |
| Identity | JWT signing and verification | `adapters.security` | `TokenService` |
| Content | Public quizzes, owned drafts, Admin visibility, internal snapshot and learning-resource APIs | `entrypoints` | `QuizController`, `ResourceController` |
| Content | Quiz, question and learning resource models | `core` | `Quiz`, `QuizQuestion`, `LearningResource` |
| Content | Quiz, question and resource persistence | `data.persistence` | `QuizRepo`, `QuizQuestionRepo`, `ResourceRepository` |
| Content | Local JWT verification and actor access | `adapters.security` | `TokenService`, `IdentityClient` |
| Membership | Entitlement and demo plan change HTTP API | `entrypoints` | `MembershipController` |
| Membership | Membership and plan state | `core` | `Membership` |
| Membership | Membership persistence | `data.persistence` | `MembershipRepository` |
| Membership | Local JWT verification and actor access | `adapters.security` | `TokenService`, `IdentityClient` |
| Interaction | Review and learner activity HTTP API | `entrypoints` | `InteractionController`, `ActivityController` |
| Interaction | Review and activity models | `core` | `ContentReview`, `LearningActivity` |
| Interaction | Review and activity persistence | `data.persistence` | `ContentReviewRepository`, `ActivityRepo` |
| Interaction | Graded-attempt consumer and RabbitMQ topology | `adapters.messaging` | `ActivityConsumer`, `ActivityMessaging` |
| Interaction | Local JWT verification and actor access | `adapters.security` | `TokenService`, `IdentityClient` |
| Content | Listening authoring, moderation, playback and exercises | `listening.entrypoints`, `listening.core`, `listening.data` | `ListeningController`, `LessonController`, `AdminListeningController`, `JdbcLessonRepository` |
| Content | Package import, source matching, provenance and media registration | `importing.entrypoints`, `importing.service`, `provenance.core`, `provenance.data` | `ImportController`, `ExamImportService`, `SourceApprovalMatcher`, `SourceApprovalRegistrySyncService` |
| Interaction | Listening progress and exercise results | `listening.entrypoints`, `listening.adapters` | `ListeningController`, `ExerciseController`, `ContentAccessClient` |
| Interaction | Reward projection, XP ledger, goals, streak and badges | `adapters.messaging`, `game.core` | `GameEventConsumer`, `GameService`, `GameStore` |
| Vocabulary | Study, owned decks, CSV and outbox publication | `entrypoints`, `core`, `data`, `adapters.messaging` | `DeckManagementService`, `DeckCsvService`, `VocabularyOutboxRelay` |
| Chatbot | HTTP, application policy and retrieval, persistence, provider and service clients | `app.entrypoints`, `app.core`, `app.data`, `app.adapters` | `conversations`, `chat_service`, `retrieval`, `knowledge_repository`, `gemini_llm`, `vocabulary_client`, `content_client` |

## 6. arc42 — Runtime view

### Scenario: Profile and Admin moderation

1. Web calls Identity through the Gateway to read or update the actor's Profile. Identity derives the user from the verified JWT. Name changes update `displayName`. Password changes validate the current password and store a new BCrypt hash. Issued tokens remain valid until expiration.
2. Admin lists accounts through Identity and grants a role to a selected user. Identity requires `rbac:manage`. The directory returns all roles on each listed account without credential fields. The existing JWT keeps its original claims until the user signs in again.
3. Admin lists or inspects quizzes through Content, then sends the current `version` and the desired `published` value. Content verifies `rbac:manage`, locks its quiz row and returns 409 for a stale version. Republishing validates the quiz. Teacher draft writes use the same row-lock boundary and additionally require ownership.
4. Hiding removes the quiz from the public catalog and unavailable snapshots return 404 to new opens. Assessment can still submit a previously opened attempt using its persisted copy and return the stored grade to its owner.

The workspace reads totals from the Identity and Content pagination contracts. Its author column uses the optional Content UUID. Identity has no protected lookup by author UUID in this revision. [API routes](../README.md#6-dịch-vụ-và-tuyến-api) · [Live evidence](SUBMISSION_EVIDENCE.md).

### Scenario: Start, answer and submit practice

```mermaid
sequenceDiagram
 actor L as Learner
 participant G as Gateway
 participant A as Assessment
 participant C as Content
 participant M as Membership
 participant DB as Assessment DB
 participant Q as RabbitMQ
 participant X as Interaction
 L->>G: POST /ms/v1/attempts {quizId} + JWT
 G->>A: Proxy request
 A->>A: Verify JWT & user ID
 A->>C: GET internal quiz snapshot (service key)
 C-->>A: Questions + immutable answer keys
 A->>M: GET internal entitlement (service key)
 M-->>A: FREE/PRO + quota
 A->>DB: Reserve daily UTC quota and save attempt and snapshots atomically
 A-->>G: IN_PROGRESS view
 G-->>L: Choices with grading feedback hidden
 L->>G: PUT choice per question
 G->>A: Proxy
 A->>DB: Lock attempt, store choice
 A-->>G: Updated attempt view
 G-->>L: Updated choice
 L->>G: POST /submit
 G->>A: Proxy
 A->>DB: Lock attempt, grade + outbox atomic commit
 A-->>G: GRADED view
 G-->>L: Grade and explanations
 Note over A,Q: Scheduled OutboxPublisher polls pending rows via OutboxRepo
 A->>Q: AttemptGraded
 Q-->>X: Durable event
 X->>X: Idempotent activity projection
```

### QA-03 availability and recovery

This is the selected runtime scenario for the evaluation. Each branch uses a different attempt and event ID. The test operator stops the relevant dependency before the learner starts and submits the attempt.

```mermaid
sequenceDiagram
 actor O as Test operator
 actor L as Learner
 participant G as Gateway
 participant A as Assessment submit
 participant DB as Assessment DB
 participant P as OutboxPublisher
 participant Q as RabbitMQ
 participant X as Interaction
 participant XD as Interaction DB
 O->>O: Stop Interaction for A or RabbitMQ for B
 L->>G: POST /ms/v1/attempts/{id}/submit
 G->>A: Forward JWT and attempt ID
 A->>DB: Lock the owned attempt
 A->>DB: Commit GRADED and AttemptGraded outbox row with published=false
 DB-->>A: Local transaction commits
 A-->>G: HTTP 200 with grade
 G-->>L: HTTP 200 with grade
 P->>DB: Poll pending rows via OutboxRepo
 alt A - Interaction stopped, RabbitMQ available
   P->>Q: Send AttemptGraded to toeic.events with attempt.graded
   Note over Q: Durable interaction.attempt-graded queue holds the message
   P->>DB: After positive correlated ACK without return, mark published=true
   O->>X: Restart Interaction
 else B - RabbitMQ stopped, Interaction running
   P-xQ: Send attempt fails while the broker is stopped
   Note over P,DB: Log retry and keep published=false
   O->>Q: Restart RabbitMQ
   P->>DB: A later poll reads the same pending eventId
   P->>Q: Send the same AttemptGraded event
   P->>DB: After positive correlated ACK without return, mark published=true
 end
 Q->>X: Deliver through interaction.attempt-graded
 X->>XD: Check eventId and insert ATTEMPT_GRADED if absent
 L->>G: GET /api/v1/interactions/activities/me
 G->>X: Forward the learner's JWT
 X->>XD: Read activities by the JWT subject
 X-->>G: HTTP 200 with matching eventId
 G-->>L: Activity visible
```

The publisher polls with a 3 s fixed delay. It uses mandatory routing and correlated publisher confirms: only a positive broker ACK without a returned message allows `published=true`. A NACK, `NO_ROUTE`, timeout or connection failure leaves the row pending; a failed database mark-published commit *after* a broker ACK can cause redelivery, which Interaction deduplicates by event ID. The latest QA-03 A/B run on checkout `ff9955b` observed HTTP 200 grading during both outages and matching activities after recovery: **29.36 s** (A) and **32.14 s** (B), measured *from submit to activity*. The older run reported **12.70 s** and **16.17 s** *from Compose restoration to observation*; these are different timing origins. [Latest QA-03 log](evidence/qa03-fault-injection-20261124-011437.txt) · [Archived QA-03 log](evidence/qa03-fault-injection-20261122-134619.txt) · [OutboxPublisher](../assessment-service/src/main/java/com/toeic/assessment/adapters/messaging/OutboxPublisher.java) · [ActivityConsumer](../interaction-service/src/main/java/com/toeic/interaction/adapters/messaging/ActivityConsumer.java)


### Vocabulary review and XP

```mermaid
sequenceDiagram
  actor L as Learner on web or Play
  participant G as Gateway
  participant V as Vocabulary
  participant VD as Vocabulary DB
  participant P as VocabularyOutboxRelay
  participant Q as RabbitMQ
  participant X as Interaction Game
  participant XD as Interaction DB
  L->>G: Complete a flashcard review
  G->>V: Forward authenticated review
  V->>V: Check version and new/due eligibility
  V->>VD: Commit progress, review log and outbox together
  V-->>G: Return updated study state
  G-->>L: Return review response
  P->>VD: Poll pending outbox
  P->>Q: Publish to toeic.events with key vocabulary.review.completed
  alt Correlated ACK and no mandatory return
    Q-->>P: Confirm delivery to broker routing
    P->>VD: Mark outbox sent in separate DB write
  else NACK, return, timeout or connection failure
    P->>VD: Keep pending for retry
  end
  Q->>X: Deliver through interaction.game-events
  alt Valid event
    X->>XD: Deduplicate eventId and activityKey, commit XP ledger
  else Malformed event
    X-->>Q: Reject without requeue
    Note over Q: Route via interaction.game-events.dlx to interaction.game-events.dlq
  end
  L->>G: Read game profile
  G->>X: GET /api/v1/interactions/game/me
  X-->>L: Return resulting XP and streak via Gateway
```

### Listening playback and progress

```mermaid
sequenceDiagram
  actor L as Learner
  participant G as Gateway
  participant C as Content Listening
  participant X as Interaction Listening
  participant XD as Interaction DB
  L->>G: Open published Listening lesson
  G->>C: Forward lesson and playback requests
  C-->>L: Return lesson and authorized playback via Gateway
  L->>G: Save lesson progress or submit exercise
  G->>X: Forward learner operation
  X->>C: Read Listening data via internal API with X-Service-Key
  X->>XD: Persist owned progress or exercise result
  X-->>L: Return learner state via Gateway
```

Content handles media reservation, upload and lesson moderation. Uploaded playback uses scoped access. Interaction owns progress and exercise results.

### Exam import, source approval and provenance

```mermaid
sequenceDiagram
  actor T as Teacher
  participant G as Gateway
  participant C as Content Import
  participant R as Source Approval Registry
  participant D as Content DB
  T->>G: Upload exam package
  G->>C: Forward package and author identity
  C->>R: Match declared source and usage
  C->>D: Store validation outcome and import job
  T->>G: Inspect owner preview
  G->>C: Read import preview
  T->>G: Commit validated import
  G->>C: Forward authenticated commit
  C->>R: Recheck source approval
  C->>D: Write imported content, provenance and media records
  C-->>T: Return commit outcome via Gateway
```

### Chatbot retrieval

Chatbot accepts authenticated conversation requests through Gateway. Its core can read TOEIC information through Vocabulary and Content adapters and retrieve tips by merging pgvector and BM25 results. The selected local or Gemini adapter generates a response within the Chatbot conversation flow. [Chatbot decision](ADR_MVP.md#adr-013--chatbot-persistence-and-ai-provider).

## 7. arc42 — Deployment view (Docker Compose)

**source-verified at `6d3a216`.** Base Compose defines 16 containers: seven apps, seven databases, Gateway and RabbitMQ. Java databases use PostgreSQL 17 and Chatbot uses PostgreSQL 17 with pgvector. Compose healthchecks cover the databases, broker and Chatbot. Application API checks are part of readiness.

```mermaid
flowchart TB
  Client["Browser"] -->|"127.0.0.1:8088 base / :18088 live"| G
  Operator["Operator"] -->|"127.0.0.1:15672 base / :15673 live"| R
  Live["DEF-A live snapshot · 14 containers<br/>Six Java apps, six DBs, Gateway and RabbitMQ"]
  subgraph Base["Base Compose default network · 16 containers"]
    G["Gateway"]
    R["RabbitMQ"]
    G --> I["Identity :8084"] --> ID[(identity-db)]
    G --> C["Content :8085"] --> CD[(content-db)]
    G --> A["Assessment :8086"] --> AD[(assessment-db)]
    G --> X["Interaction :8083"] --> XD[(interaction-db)]
    G --> M["Membership :8082"] --> MD[(membership-db)]
    G --> V["Vocabulary :8087"] --> VD[(vocabulary-db)]
    G --> B["Chatbot :8089 · base only"] --> BD[("chatbot-db pgvector · base only")]
    A --> R
    V --> R
    R --> X
  end
```

The [E2E override](../docker-compose.e2e.yml) adjusts Gateway and Content. As of `8ed885d`, Full includes Chatbot and its database and configures local fake AI adapters. Minimal keeps its eight-container subset. The wrapper uses the isolated `toeic-e2e` project and loopback 18088/15673. **runtime-verified by DEF-A.** The live 18088 stack had 14 containers. The two absent containers were Chatbot and its database. Image SHA and digest are pending. **test-verified by DEF-A.** Full wrapper validation at the historical `6d3a216` baseline failed its service inventory check. [Validation evidence](VALIDATION_STATUS.md#def-a-verification-at-6d3a216).

## 8. arc42 — Crosscutting concepts

- **Security.** BCrypt for identity password storage. Services verify HMAC-SHA256, expiration, issuer and audience, and derive the actor UUID from the token. Identity and Content enforce `rbac:manage` for Admin endpoints. Content limits Teacher writes to drafts owned by the actor. Gateway blocks internal snapshot, entitlement, Listening and Chatbot paths, and Chatbot health. Per-IP rate limits cover login/register, Vocabulary lookup, Vocabulary saved-card/copy/import, and Chatbot. Media routing omits query strings from access logs.
- **Data integrity:** pessimistic lock on attempt for save/submit; idempotent submit; immutable snapshots; outbox saved inside grading transaction. No distributed transaction across Content/Membership and Assessment, because snapshot and entitlement are read before local commit. A membership changing concurrently can produce an entitlement race—acceptable for this educational MVP, not a billing guarantee.
- **Observability:** `docker compose logs`, RabbitMQ dashboard, health by endpoint; structured traces not implemented.
- **Data and privacy:** each database belongs to a single service. The public review GET exposes reviewer UUID. Interaction activity is queried by the user from the verified token.
- **API resilience:** direct synchronous service calls with timeouts; circuit breaker/retry are suggested production extensions, not implemented.

## 9. arc42 — Architectural decisions

See [ADR-001 to ADR-013](ADR_MVP.md) for the original decisions and extensions covering Vocabulary, source approval, Expo and Chatbot.

### Structured exam revisions and immutable snapshots

Content owns the exam set, its revisions and the seven-Part blueprint. Flyway
V14 adds the structured tables in the Content database. The public catalog
reads the active publication and exposes metadata and plan requirements.
Assessment uses the [structured exam contract](EXAM_STRUCTURED_CONTRACT.md)
to fetch the ordered snapshot and persist the structure, media references and
answer key when starting an attempt.

**Decision.** Import validates and stages a complete revision. Upload validates
each declared asset against its checksum and the shared media validators.
Publish checks readiness and atomically swaps the active revision under a
lock on the exam set. To edit a published exam, import a higher revision.
Archive removes the active publication and retains previously published
assets for existing attempts.

**Consequences.** Revision-specific media IDs remain stable when the catalog
changes. Media bytes are stored with the asset in PostgreSQL so readiness and
storage commit together. Database capacity needs to account for retained
audio and images. Nginx blocks the internal prefix, and Content checks the
service key before serving snapshots and media.

## 10. arc42 — Quality requirements

Use the [six-field QA-01 to QA-04 definitions](#quality-attribute-scenarios) and [ADD traceability](#add-traceability) to compare targets with the archived results. The [report template](REPORT_TEMPLATE.md) groups the measured evidence and the KTHDV diagrams.

## 11. arc42 — Risks & technical debt

1. **Defense scope.** Listening media and imports need licensed or approved fixture sources. Use synthetic demo packages and confirm lesson playback on the selected target.
2. **Symmetric signing key shared with all services**: change to RS256/EdDSA JWKS and key rotation.
3. **No instant token revocation**: short-lived 30min token; implement central revocation/version check if required.
4. **Demo-only membership plan upgrade**: users can self-activate PRO when flag is true; never accept as paid entitlement.
5. **Outbox is at-least-once, not exactly-once**: correlated broker confirms and mandatory returns are implemented, but broker ACK and SQL `published` commit are not atomic. Retry may produce duplicates; Interaction deduplicates by event ID. The Vocabulary event flow has a dedicated Game DLQ. Assessment activity has its own queue and deduplication path.
6. **Assessment dependency boundaries**. The application and domain share the core package, and the application depends on concrete HTTP, JWT and JDBC adapters. [Assessment DDD review](ASSESSMENT_DDD.md#8-giới-hạn-và-cải-tiến-sau-mvp)
7. **Runtime evidence scope.** DEF-A reports CI QA-02/03 coverage at `6d3a216`. QA-01 needs a current authenticated 403 and matching SQL counts, and QA-04 needs a current isolated k6 measurement. Image provenance and demo smoke are pending. [Validation status](VALIDATION_STATUS.md).
8. **Admin limits.** Content stores one visibility flag. A hidden quiz shares the draft state, and an eligible owner can edit and publish it again. The upgrade supports additive grants. Role revocation and a moderation audit trail are outside this release. [ADR-008](ADR_MVP.md#adr-008--admin-boundaries-and-versioned-quiz-visibility)

## 12. arc42 — Glossary

| Term | Definition |
|---|---|
| Bounded Context | Autonomous ownership of a business model |
| Aggregate | Consistency boundary inside one domain |
| Assessment snapshot | Immutable content copied into attempt at its creation |
| Outbox | Local table atomically recording events before async publish |
| Entitlement | Membership right that gates access to premium quiz |
| API Gateway | Public ingress that routes requests to independent services |
