# Architecture Decision Records — TOEIC Microservices MVP

## ADR-001 — Five business services vs one modular monolith

**Historical decision.** Extended by ADR-009 and ADR-013 as the platform grew to seven bounded contexts.

**Status:** Accepted for course MVP. **Context:** KTHDV requires at least four core microservices and Gateway. Monolith is more operationally simple but does not demonstrate independent service/database ownership. **Decision:** Identity, Content, Assessment, Interaction and Membership deployed independently with five databases. **Consequence:** More operations complexity, no FK across services, network failure handling. **Alternative rejected:** rename package without independent processes.

## ADR-002 — JWT access tokens for Identity

**Historical decision.** Extended by permission and ownership checks for Listening and Vocabulary.

**Status:** Accepted for demo, production hardening pending. **Context:** original platform uses opaque bearer sessions stored in DB; KTHDV Hướng 3 requires IAM issuing JWT with roles/permissions. **Decision:** 30-minute HS256 signed tokens with role, permissions, subject, issuer, audience and expiration. Verify at service; do not accept `userId` from body. **Tradeoff:** revocation delayed, secret shared by services. **Recommended production:** RS256/EdDSA with JWKS, refresh/rotation/revocation.

## ADR-003 — RabbitMQ + transactional outbox

**Historical decision.** Extended by ADR-009 for Vocabulary reviews and Gamification.

**Status:** Accepted; correlated publisher confirms and mandatory returns implemented. **Context:** grading must not depend on Interaction uptime. **Decision:** save grade and outbox in one Assessment DB transaction. A scheduled publisher sends `AttemptGraded` with mandatory routing and a correlation ID, waits for the correlated broker ACK, and marks the row published only after a positive ACK without a returned message. On NACK, `NO_ROUTE`, timeout or connection failure the row remains pending; an outstanding publisher connection is reset before retry. Interaction deduplicates by event ID. **Alternative:** synchronous HTTP write to Interaction (rejected: failure coupling). **Tradeoff:** broker ACK and SQL mark-published commit are not atomic; failures between them can cause duplicate deliveries (at-least-once, not exactly-once). Multi-publisher coordination and poison-row isolation require further work. [F-02 fixture protocol](../tests/f02_integration.md).

## ADR-004 — PostgreSQL per service

**Historical decision.** Extended to Vocabulary and the separate pgvector database in ADR-013.

**Status:** Accepted. **Context:** domain separation and transactional correctness. **Decision:** separate PostgreSQL databases; each service owns migrations and tables; cross-service reference userId, quizId are UUID without FK across DB. **Alternative:** shared DB schema (rejected because it hides coupling). **Tradeoff:** reference integrity verified through API and business rules.

## ADR-005 — Small standalone web UI

**Historical decision.** Superseded for public delivery by React at `/` and the Expo export in ADR-012. The standalone UI is retained in `web/`.

**Status:** Accepted for exam demo. **Context:** existing complete React and React Native UIs depend on monolith endpoints; migrating all features is substantially larger. **Decision:** a small same-origin HTML/CSS/JS frontend served by Nginx tests the new 5-service workflow without copying old UI. **Consequence:** works for grading demonstration; does not prove full compatibility with existing frontend. Later migration via Strangler Fig routing and frontend contract adapters.

## ADR-006 — Attempt as the Assessment Aggregate Root

**Historical decision.** Retained for Assessment.


**Status.** Accepted and implemented.

**Context.** Answering and grading a practice attempt must follow the same state rules. Each attempt must use the question snapshot captured at start.

**Decision.** Keep `answer` and `grade` on `Attempt`, and delegate selection validation and correctness to `AttemptQuestion`. Use `IN_PROGRESS` and `GRADED`. The application loads children by attempt and takes a pessimistic write lock on the root for both answer and submit. On the first grade it saves the result and outbox row in one transaction.

**Trade-off.** A service-only state model would leave the grading rules in orchestration code. The chosen aggregate makes rules directly unit-testable and retains existing JPA mappings and the separate child store. The application is responsible for supplying all children for grading. The archived QA-02 run observed ten identical grades and one outbox row for the same attempt. [QA-02 log](evidence/qa02-concurrent-submit.txt) · [ADD traceability](EXAM_ARCHITECTURE.md#add-traceability)

## ADR-007 — Persistence ports for Assessment use cases

**Historical decision.** Retained for Assessment.


**Status.** Accepted and implemented.

**Context.** Use-case tests need to isolate orchestration from Spring Data JPA while preserving the existing schema and lock semantics.

**Decision.** Inject `AttemptStore`, `AttemptQuestionStore` and `OutboxStore` into `AttemptApplicationService`. Their `Jpa*Store` adapters delegate to Spring Data repositories. Keep `lockOwn` in the attempt port and implement it in `AttemptRepo`. The scheduled publisher uses `OutboxRepo` for polling and updating, and quota reservation uses the dedicated JDBC component.

**Trade-off.** Direct Spring Data injection would remove adapter classes while coupling use-case tests to repository interfaces from the framework. Separate domain and persistence entities would add mapping and transaction verification. The selected boundary isolates persistence calls for use-case tests and keeps JPA annotations on the mapped model. See the [dependency review](ASSESSMENT_DDD.md#5-application-services-ports-và-hướng-phụ-thuộc).

## ADR-008 — Admin boundaries and versioned quiz visibility

**Historical decision.** Extended for new domains by ADR-010 and ADR-011. The quiz decision applies to quizzes.


**Status.** Accepted for the exam upgrade.

**Context.** Admin needs account discovery, role grants and quiz moderation. A quiz can already have active or graded attempts when Admin hides it.

**Decision.** Identity owns directory search, additive role grants and self-service Profile. Content owns quiz visibility. Each service checks `rbac:manage` on Admin calls through the Gateway. Content checks the version under its local quiz row lock and validates publication. Assessment grades from its own persisted snapshot. The workspace uses the Content author UUID when present.

**Trade-off.** Reusing the visibility flag avoids a migration before the exam. Hidden quizzes share draft behavior, including the owner's ability to publish a valid draft. Distinguishing a moderation hold would need a separate lifecycle and policy. Resolving author names would need a narrow Identity lookup authorized for that purpose. Profile password changes affect subsequent authentication, while existing JWTs keep their expiration.

**Evidence.** The live suite checked five protected routes, stale versions, loss of public visibility and successful grading during the hide interval. [Live API and Edge](evidence/exam-upgrade-20261124-122302-live-admin-edge.txt).

## ADR-009 — Vocabulary outbox and idempotent XP

**Accepted · source-verified at `6d3a216`.** Vocabulary commits a completed review and its outbox record together. The relay publishes to the durable topic exchange `toeic.events` with routing key `vocabulary.review.completed`. A positive correlated ACK without a mandatory return permits a subsequent SQL update to mark the row sent. The separate broker and DB operations allow redelivery after a failure.

Interaction consumes `interaction.game-events`. Gamification deduplicates the event and the award key and keeps the XP ledger with its local points and streak state. The queue binds through `interaction.game-events.dlx` to `interaction.game-events.dlq` for rejected messages such as malformed payloads. Vocabulary owns the study record, and Interaction owns the reward projection. XP can appear after the review response. [Vocabulary messaging](../vocabulary-service/src/main/java/com/toeic/vocabulary/adapters/messaging/) · [Interaction messaging](../interaction-service/src/main/java/com/toeic/interaction/adapters/messaging/) · [Game core](../interaction-service/src/main/java/com/toeic/interaction/game/core/).

## ADR-010 — Deck status, visibility and access

**Accepted · source-verified at `6d3a216`.** Vocabulary tracks status (`ACTIVE`, `ARCHIVED`, `DELETED`, `REMOVED`) separately from visibility (`PRIVATE`, `PUBLIC`). The compatibility flag follows `published = (ACTIVE && PUBLIC)`. The owner manages lifecycle with optimistic preconditions and publication metadata. Admin moderation has its own actions and audit records. Public discovery is limited to active public decks. Copying creates a separate owned deck under the access rules. Restore from deletion returns the deck to active/private. [Deck core](../vocabulary-service/src/main/java/com/toeic/vocabulary/core/) · [Vocabulary migrations](../vocabulary-service/src/main/resources/db/migration/).

## ADR-011 — Source Registry, import provenance and media

**Accepted · source-verified at `6d3a216`.** Content maintains an approved source registry and checks each package declaration against source and usage policy during validation and commit. The import workflow separates owner preview and validation from commit. Content records provenance alongside imported material and registers quiz media in its own database. Listening media and publication have their own lifecycle and access checks. An approved fixture makes the decision reproducible during rehearsal. [Registry rules](../content-service/src/main/java/com/toeic/content/provenance/) · [Import workflow](../content-service/src/main/java/com/toeic/content/importing/) · [Content migrations](../content-service/src/main/resources/db/migration/).

## ADR-012 — Expo web export at /play/

**Accepted · source-verified at `6d3a216`.** Build the Expo web export alongside the React app in the Gateway image. Nginx serves the Expo client at `/play/` and the primary React client at `/`. The export uses the same origin and Gateway APIs for study and XP. This keeps one published web ingress and gives the Track V demo a dedicated study surface. [Gateway build](../gateway/Dockerfile) · [Routing](../gateway/nginx.conf) · [Expo project](../play-app/).

## ADR-013 — Chatbot persistence and AI provider

**Accepted · source-verified at `6d3a216`.** FastAPI Chatbot owns conversation and knowledge persistence in a separate PostgreSQL 17 database with pgvector and Alembic migrations. Retrieval fuses dense vector results and Okapi BM25 using reciprocal rank fusion. Core ports isolate persistence, retrieval inputs and the AI adapters. TOEIC domain lookups use HTTP clients for Vocabulary and Content.

`CHATBOT_LLM_MODE=auto` selects Gemini LLM and embeddings if a key is present and local deterministic adapters otherwise. Explicit `gemini` requires a key. Explicit `fake` uses local adapters. Reingest or refresh vectors when switching embedding models. Availability on the defense target is tracked separately. [Adapter wiring](../chatbot-service/app/main.py) · [Settings](../chatbot-service/app/settings.py) · [Retrieval](../chatbot-service/app/core/retrieval.py) · [Schema](../chatbot-service/migrations/versions/0001_initial_chatbot_schema.py).
