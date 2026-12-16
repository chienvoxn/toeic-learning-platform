package com.toeic.content.entrypoints;

import com.toeic.content.adapters.http.MembershipClient;
import com.toeic.content.adapters.http.MembershipClient.EntitlementStatus;
import com.toeic.content.adapters.security.IdentityClient;
import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.core.Quiz;
import com.toeic.content.core.QuizQuestion;
import com.toeic.content.data.persistence.QuizQuestionRepo;
import com.toeic.content.data.persistence.QuizRepo;
import com.toeic.content.data.persistence.QuizWriter;
import com.toeic.content.data.persistence.ContentProvenanceRepository;
import com.toeic.content.data.persistence.ContentProvenanceRepository.QuizProvenanceRecord;
import com.toeic.content.entrypoints.QuizConflictException.ConflictCode;
import com.toeic.content.media.core.EntitlementUnavailable;
import com.toeic.content.media.service.QuizMediaLinks;
import com.toeic.content.media.service.QuizMediaUpload;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/ms/v1/contents")
public class QuizController {
    private static final Logger log = LoggerFactory.getLogger(QuizController.class);
    private static final java.util.regex.Pattern SHA256_HEX = java.util.regex.Pattern.compile("^[0-9a-fA-F]{64}$");
    private final QuizRepo quizzes;
    private final QuizQuestionRepo questions;
    private final IdentityClient identity;
    private final QuizWriter quizWriter;
    private final ContentProvenanceRepository provenance;
    private final byte[] internalKey;
    private final Path mediaStorageDir;
    private final QuizMediaLinks mediaLinks;
    private final QuizMediaUpload mediaUpload;
    private final MembershipClient membershipClient;
    private final TransactionTemplate readTx;

    private static TransactionTemplate createReadTx(PlatformTransactionManager transactionManager) {
        if (transactionManager == null) {
            return null;
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return tx;
    }

    @ExceptionHandler(QuizMediaLinks.InvalidReference.class)
    ResponseEntity<Map<String, String>> invalidMediaReference() {
        return ResponseEntity.badRequest().body(Map.of(
                "code", "MEDIA_REFERENCE_INVALID", "message", "Invalid media reference"));
    }

    @ExceptionHandler(QuizMediaUpload.InvalidMedia.class)
    ResponseEntity<Map<String, String>> invalidMedia() {
        return ResponseEntity.badRequest().body(Map.of(
                "code", "MEDIA_INVALID", "message", "Invalid media content"));
    }

    @Autowired
    public QuizController(QuizRepo quizzes, QuizQuestionRepo questions, IdentityClient identity,
                   QuizWriter quizWriter, ContentProvenanceRepository provenance,
                   QuizMediaLinks mediaLinks, QuizMediaUpload mediaUpload,
                   MembershipClient membershipClient,
                   PlatformTransactionManager transactionManager,
                   @Value("${services.internal-key}") String internalKey,
                   @Value("${media.storage.dir:/var/toeic/media}") String mediaStoragePath) {
        this.quizzes = quizzes;
        this.questions = questions;
        this.identity = identity;
        this.quizWriter = quizWriter;
        this.provenance = provenance;
        this.mediaLinks = mediaLinks;
        this.mediaUpload = mediaUpload;
        this.membershipClient = membershipClient;
        this.readTx = createReadTx(transactionManager);
        this.internalKey = internalKey.getBytes(StandardCharsets.UTF_8);
        this.mediaStorageDir = Paths.get(mediaStoragePath).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.mediaStorageDir);
        } catch (IOException e) {
            System.err.println("Warning: could not create media storage dir: " + e.getMessage());
        }
    }

    public record QuizView(UUID id, String title, int part, boolean premium, long count) {}
    public record PublicQuestion(
            UUID id,
            String prompt,
            Map<String, String> choices,
            String passageText,
            String audioUrl,
            String imageUrl,
            UUID groupId,
            String mediaAccess
    ) {}
    public record QuizDetail(QuizView quiz, String access, String accessReason, List<PublicQuestion> questions) {}
    public record InternalQuestion(
            UUID id,
            String prompt,
            Map<String, String> choices,
            String correctChoice,
            String explanation,
            String passageText,
            String audioUrl,
            String imageUrl,
            UUID groupId
    ) {}
    public record Snapshot(QuizView quiz, List<InternalQuestion> questions) {}

    public record QuestionInput(
            @NotNull @Size(max = 10000) String prompt,
            @NotNull @Size(max = 255) String a,
            @NotNull @Size(max = 255) String b,
            @NotNull @Size(max = 255) String c,
            @Size(max = 255) String d,
            @Pattern(regexp = "[A-D]?") String answer,
            @NotNull @Size(max = 10000) String explanation,
            @Size(max = 20000) String passageText,
            @Size(max = 512) String audioUrl,
            @Size(max = 512) String imageUrl,
            UUID groupId
    ) {}

    public record QuizInput(
            @NotNull @Size(max = 255) String title,
            @Min(1) @Max(7) int part,
            boolean premium,
            @NotNull @Size(max = 200) List<@NotNull @Valid QuestionInput> questions
    ) {}

    public enum ProvenanceStatus { NONE, REVIEW_REQUIRED, REVIEWED }
    public record ProvenanceSourceView(
            String sourceId,
            String revision,
            String kind,
            String licenseSpdx,
            String licenseTextSha256,
            Boolean attributionRequired,
            OffsetDateTime approvedAt,
            SourceMetadataView metadata
    ) {}

    public record SourceMetadataView(String name, String url, OffsetDateTime retrievedAt, String attributionText) {}
    public record ProvenanceView(
            boolean reviewRequired,
            OffsetDateTime reviewedAt,
            String recordVersion,
            ProvenanceSourceView source
    ) {}
    public record ProvenanceReviewResponse(
            UUID quizId,
            boolean reviewed,
            OffsetDateTime reviewedAt,
            boolean alreadyReviewed
    ) {}

    public record DraftUpdate(@NotNull @PositiveOrZero Long version, @Valid @NotNull QuizInput quiz) {}
    public record PublishRequest(@NotNull @PositiveOrZero Long version) {}
    public record OwnedQuiz(UUID id, String title, int part, boolean premium, long count, String status,
                            long version, ProvenanceView provenance) {}
    public record DraftDetail(OwnedQuiz quiz, List<QuestionInput> questions) {}

    public record AdminQuiz(UUID id, String title, int part, boolean premium, long count, String status,
                            long version, UUID ownerUserId, ProvenanceStatus provenanceStatus) {}
    public record AdminQuizzes(List<AdminQuiz> quizzes, long total, int page, int size) {}
    public record AdminQuizDetail(AdminQuiz quiz, List<PublicQuestion> questions) {}
    public record VisibilityChange(@NotNull @PositiveOrZero Long version, @NotNull Boolean published) {}
    public record MediaUploadResponse(String url, String mediaType, long size, UUID mediaId) {}

    private void requireAdmin(String bearer) {
        if (!identity.actor(bearer).can("rbac:manage")) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private UUID author(String bearer) {
        var actor = identity.actor(bearer);
        if (!actor.can("content:write")) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return actor.userId();
    }

    // --- Media Upload ---

    @PostMapping("/media/upload")
    public MediaUploadResponse uploadMedia(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @RequestParam("file") MultipartFile file
    ) {
        UUID uploader = author(bearer);
        if (file.getSize() > 20 * 1024 * 1024) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "File exceeds 20MB limit");

        try (InputStream in = file.getInputStream()) {
            var upload = mediaUpload.store(uploader, mediaStorageDir, file.getOriginalFilename(),
                    file.getContentType(), in);
            String name = upload.fileName();
            return new MediaUploadResponse("/ms/v1/contents/media/" + name,
                    name.substring(name.lastIndexOf('.') + 1), upload.sizeBytes(), upload.mediaId());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to store media file");
        }
    }

    // --- Quiz Catalog Endpoints ---

    @GetMapping("/quizzes")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<QuizView> catalog() {
        var rows = quizzes.findByPublishedTrueOrderByTitleAsc();
        var counts = questionCounts(rows);
        return rows.stream().map(quiz -> publicView(quiz, counts.getOrDefault(quiz.quizId, 0L))).toList();
    }

    @GetMapping("/quizzes/{id}")
    public QuizDetail detail(
            @PathVariable UUID id,
            @RequestHeader(value = "Authorization", required = false) String bearer) {
        Quiz quiz = readTx.execute(status -> published(id));
        if (!quiz.premium) {
            var rows = readTx.execute(status -> questions.findInQuizOrder(id));
            return new QuizDetail(
                    publicView(quiz, rows.size()),
                    "FULL",
                    null,
                    rows.stream().map(this::toPublicQuestion).toList());
        }
        TokenService.Actor actor = optionalActor(bearer);
        if (actor == null) {
            long count = readTx.execute(status -> questionCounts(List.of(quiz)).getOrDefault(quiz.quizId, 0L));
            return new QuizDetail(publicView(quiz, count), "METADATA_ONLY", "LOGIN_REQUIRED", List.of());
        }
        EntitlementStatus entitlement = membershipClient.checkEntitlement(actor.userId());
        if (entitlement == EntitlementStatus.UNAVAILABLE) {
            throw new EntitlementUnavailable();
        }
        if (entitlement == EntitlementStatus.NOT_PRO) {
            long count = readTx.execute(status -> questionCounts(List.of(quiz)).getOrDefault(quiz.quizId, 0L));
            return new QuizDetail(publicView(quiz, count), "METADATA_ONLY", "PREMIUM_REQUIRED", List.of());
        }
        var rows = readTx.execute(status -> questions.findInQuizOrder(id));
        return new QuizDetail(
                publicView(quiz, rows.size()),
                "FULL",
                null,
                rows.stream().map(q -> toProPublicQuestion(quiz.quizId, q)).toList());
    }

    private TokenService.Actor optionalActor(String bearer) {
        if (bearer == null || bearer.isBlank()) {
            return null;
        }
        try {
            return identity.actor(bearer);
        } catch (ResponseStatusException ex) {
            return null;
        }
    }

    @GetMapping("/quizzes/internal/{id}/snapshot")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot snapshot(@PathVariable UUID id, @RequestHeader("X-Service-Key") String serviceKey) {
        if (!MessageDigest.isEqual(serviceKey.getBytes(StandardCharsets.UTF_8), internalKey)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Quiz quiz = published(id);
        var rows = questions.findInQuizOrder(id);
        return new Snapshot(publicView(quiz, rows.size()), rows.stream()
                .map(this::toInternalQuestion).toList());
    }

    // --- Teacher Authoring Endpoints ---

    @PostMapping("/quizzes")
    @Transactional
    public QuizView create(@RequestHeader(value = "Authorization", required = false) String bearer,
                           @Valid @RequestBody QuizInput input) {
        UUID owner = author(bearer);
        requirePublishable(input.title(), input.part(), input.questions());
        var quiz = insert(owner, input, true);
        return publicView(quiz, input.questions().size());
    }

    @GetMapping("/quizzes/mine")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResponseEntity<List<OwnedQuiz>> mine(@RequestHeader(value = "Authorization", required = false) String bearer) {
        var rows = quizzes.findByOwnerUserIdOrderByTitleAscQuizIdAsc(author(bearer));
        var counts = questionCounts(rows);
        var provs = provenance.findQuizProvenanceByIds(rows.stream().map(q -> q.quizId).toList());
        var body = rows.stream()
                .map(quiz -> ownedView(quiz, counts.getOrDefault(quiz.quizId, 0L), provs.get(quiz.quizId)))
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @PostMapping("/quizzes/drafts")
    @Transactional
    public ResponseEntity<DraftDetail> createDraft(@RequestHeader(value = "Authorization", required = false) String bearer,
                                                   @Valid @RequestBody QuizInput input) {
        var quiz = insert(author(bearer), input, false);
        var body = draftView(quiz, questions.findInQuizOrder(quiz.quizId), null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @GetMapping("/quizzes/{id}/draft")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResponseEntity<DraftDetail> readDraft(@RequestHeader(value = "Authorization", required = false) String bearer, @PathVariable UUID id) {
        Quiz quiz = quizzes.findByQuizIdAndOwnerUserId(id, author(bearer)).orElseThrow(QuizController::notFound);
        requireDraft(quiz);
        var prov = provenance.findQuizProvenance(id).orElse(null);
        var body = draftView(quiz, questions.findInQuizOrder(id), prov);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @PutMapping("/quizzes/{id}/draft")
    @Transactional
    public ResponseEntity<DraftDetail> updateDraft(@RequestHeader(value = "Authorization", required = false) String bearer, @PathVariable UUID id,
                                                   @Valid @RequestBody DraftUpdate update) {
        UUID actor = author(bearer);
        Quiz quiz = lockDraft(id, actor, update.version());
        QuizInput input = update.quiz();
        var previous = questions.findInQuizOrder(id);
        var replacements = questionRows(id, input.part(), input.questions());
        mediaLinks.replace(actor, id, previous, replacements);
        quiz.title = input.title();
        quiz.part = input.part();
        quiz.premium = input.premium();
        quiz.version++;
        questions.deleteAllForQuiz(id);
        questions.saveAll(replacements);
        var prov = provenance.findQuizProvenance(id).orElse(null);
        var body = draftView(quiz, questions.findInQuizOrder(id), prov);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @PostMapping("/quizzes/{id}/publish")
    @Transactional
    public ResponseEntity<OwnedQuiz> publish(@RequestHeader(value = "Authorization", required = false) String bearer, @PathVariable UUID id,
                                             @Valid @RequestBody PublishRequest input) {
        Quiz quiz = lockDraft(id, author(bearer), input.version());
        var rows = questions.findInQuizOrder(id);
        var prov = requireReleasable(quiz, rows);
        quiz.published = true;
        quiz.version++;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ownedView(quiz, rows.size(), prov));
    }

    @PostMapping("/quizzes/{quizId}/provenance/review")
    @Transactional
    public ResponseEntity<ProvenanceReviewResponse> reviewProvenance(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @PathVariable UUID quizId,
            @RequestBody(required = false) JsonNode body) {
        UUID actorId = author(bearer);
        Quiz quiz = quizzes.findForWriteByQuizIdAndOwnerUserId(quizId, actorId).orElseThrow(QuizController::notFound);
        if (body == null || !body.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid review request body");
        }
        JsonNode ack = body.get("acknowledged");
        if (ack == null || !ack.isBoolean() || !ack.asBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "acknowledged must be boolean true");
        }
        QuizProvenanceRecord prov = provenance.findQuizProvenance(quizId)
                .orElseThrow(() -> new QuizConflictException(ConflictCode.PROVENANCE_NOT_APPLICABLE));
        if (prov.reviewedAt() != null) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new ProvenanceReviewResponse(quizId, true, prov.reviewedAt(), true));
        }
        if (!hasValidSourceProfile(prov)) {
            log.warn("Provenance review rejected for quiz {} due to unavailable source profile {}", quizId, prov.provenanceSourceId());
            throw new QuizConflictException(ConflictCode.PROVENANCE_SOURCE_UNAVAILABLE);
        }
        if (quiz.published) {
            throw new QuizConflictException(ConflictCode.QUIZ_ALREADY_PUBLISHED);
        }
        int updated = provenance.markReviewedIfUnreviewed(quizId, actorId);
        QuizProvenanceRecord latest = provenance.findQuizProvenance(quizId)
                .orElseThrow(() -> new QuizConflictException(ConflictCode.PROVENANCE_NOT_APPLICABLE));
        if (updated > 0) {
            log.info("Provenance reviewed for quizId={} reviewedBy={}", quizId, actorId);
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new ProvenanceReviewResponse(quizId, true, latest.reviewedAt(), false));
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ProvenanceReviewResponse(quizId, true, latest.reviewedAt(), true));
    }

    // --- Admin Endpoints ---

    @GetMapping("/quizzes/admin")
    @Transactional(readOnly = true)
    public AdminQuizzes adminList(@RequestHeader(value = "Authorization", required = false) String bearer,
                                  @RequestParam(defaultValue = "") String q,
                                  @RequestParam(defaultValue = "ALL") String status,
                                  @RequestParam(defaultValue = "0") int part,
                                  @RequestParam(defaultValue = "0") int page) {
        requireAdmin(bearer);
        if (q.length() > 120 || page < 0 || page > 100000 || part < 0 || part > 7
                || !List.of("ALL", "PUBLISHED", "DRAFT").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        int size = 20;
        var result = quizzes.searchAdmin(q.trim(), status, part,
                PageRequest.of(page, size, Sort.by("title", "quizId")));
        var content = result.getContent();
        var counts = questionCounts(content);
        var provs = provenance.findQuizProvenanceByIds(content.stream().map(quiz -> quiz.quizId).toList());
        return new AdminQuizzes(content.stream()
                .map(quiz -> adminView(quiz, counts.getOrDefault(quiz.quizId, 0L), provs.get(quiz.quizId))).toList(),
                result.getTotalElements(), page, size);
    }

    @GetMapping("/quizzes/admin/{id}")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminQuizDetail adminDetail(@RequestHeader(value = "Authorization", required = false) String bearer,
                                       @PathVariable UUID id) {
        requireAdmin(bearer);
        Quiz quiz = quizzes.findById(id).orElseThrow(QuizController::notFound);
        var rows = questions.findInQuizOrder(id);
        var prov = provenance.findQuizProvenance(id).orElse(null);
        return new AdminQuizDetail(adminView(quiz, rows.size(), prov), rows.stream()
                .map(this::toPublicQuestion).toList());
    }

    @PostMapping("/quizzes/admin/{id}/visibility")
    @Transactional
    public AdminQuiz setVisibility(@RequestHeader(value = "Authorization", required = false) String bearer,
                                   @PathVariable UUID id,
                                   @Valid @RequestBody VisibilityChange change) {
        requireAdmin(bearer);
        Quiz quiz = quizzes.lockAdmin(id).orElseThrow(QuizController::notFound);
        if (quiz.version != change.version()) {
            throw new QuizConflictException(ConflictCode.VERSION_CONFLICT);
        }
        QuizProvenanceRecord prov;
        if (change.published() && !quiz.published) {
            var rows = questions.findInQuizOrder(id);
            prov = requireReleasable(quiz, rows);
        } else {
            prov = provenance.findQuizProvenance(id).orElse(null);
        }
        quiz.published = change.published();
        quiz.version++;
        return adminView(quiz, questions.countByQuizId(id), prov);
    }

    // --- Helper Validation & Mapping Methods ---

    private Quiz published(UUID id) {
        return quizzes.findById(id).filter(quiz -> quiz.published).orElseThrow(QuizController::notFound);
    }

    private Quiz lockDraft(UUID id, UUID owner, long expectedVersion) {
        Quiz quiz = quizzes.findForWriteByQuizIdAndOwnerUserId(id, owner).orElseThrow(QuizController::notFound);
        requireDraft(quiz);
        if (quiz.version != expectedVersion) throw new QuizConflictException(ConflictCode.VERSION_CONFLICT);
        return quiz;
    }

    private static void requireDraft(Quiz quiz) {
        if (quiz.published) throw new QuizConflictException(ConflictCode.QUIZ_ALREADY_PUBLISHED);
    }

    private QuizProvenanceRecord requireReleasable(Quiz quiz, List<QuizQuestion> rows) {
        requirePublishable(quiz.title, quiz.part, rows.stream().map(QuizController::editableQuestion).toList());
        QuizProvenanceRecord prov = provenance.findQuizProvenance(quiz.quizId).orElse(null);
        if (prov != null) {
            if (!hasValidSourceProfile(prov)) {
                log.warn("Release blocked for quiz {} due to unavailable source profile {}", quiz.quizId, prov.provenanceSourceId());
                throw new QuizConflictException(ConflictCode.PROVENANCE_SOURCE_UNAVAILABLE);
            }
            if (prov.reviewedAt() == null) {
                throw new QuizConflictException(ConflictCode.PROVENANCE_REVIEW_REQUIRED);
            }
        }
        return prov;
    }

    private static void requirePublishable(String title, int part, List<QuestionInput> rows) {
        if (title.isBlank() || rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Title and questions cannot be empty");
        }

        for (int i = 0; i < rows.size(); i++) {
            QuestionInput q = rows.get(i);
            if (q.prompt().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question " + (i + 1) + " prompt is blank");
            }
            if (q.a().isBlank() || q.b().isBlank() || q.c().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question " + (i + 1) + " options A-C cannot be blank");
            }
            // Part 2 has exactly 3 choices (A, B, C)
            if (part == 2) {
                if (q.answer() == null || !List.of("A", "B", "C").contains(q.answer())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Part 2 question " + (i + 1) + " answer must be A, B, or C");
                }
            } else {
                // Other parts require option D and answer in A-D
                if (q.d() == null || q.d().isBlank()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question " + (i + 1) + " option D cannot be blank");
                }
                if (q.answer() == null || !List.of("A", "B", "C", "D").contains(q.answer())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question " + (i + 1) + " answer must be A, B, C, or D");
                }
            }
            if (q.explanation().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question " + (i + 1) + " explanation is required");
            }
        }
    }

    private Quiz insert(UUID owner, QuizInput input, boolean published) {
        Quiz quiz = new Quiz(owner, input.title(), input.part(), input.premium(), published);
        var rows = questionRows(quiz.quizId, input.part(), input.questions());
        mediaLinks.replace(owner, quiz.quizId, List.of(), rows);
        return quizWriter.insert(quiz, rows);
    }

    private static List<QuizQuestion> questionRows(UUID quizId, int part, List<QuestionInput> inputs) {
        var rows = new ArrayList<QuizQuestion>(inputs.size());
        for (int i = 0; i < inputs.size(); i++) {
            QuestionInput q = inputs.get(i);
            String answer = q.answer() == null || q.answer().isEmpty() ? null : q.answer();
            String optD = (part == 2) ? null : q.d();
            rows.add(new QuizQuestion(
                    quizId,
                    i + 1,
                    q.prompt(),
                    q.a(),
                    q.b(),
                    q.c(),
                    optD,
                    answer,
                    q.explanation(),
                    q.passageText(),
                    q.audioUrl(),
                    q.imageUrl(),
                    q.groupId()
            ));
        }
        return rows;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static Map<String, String> options(QuizQuestion q) {
        Map<String, String> opts = new LinkedHashMap<>();
        opts.put("A", q.optionA);
        opts.put("B", q.optionB);
        opts.put("C", q.optionC);
        if (q.optionD != null && !q.optionD.isBlank()) {
            opts.put("D", q.optionD);
        }
        return opts;
    }

    private PublicQuestion toPublicQuestion(QuizQuestion q) {
        return new PublicQuestion(
                q.questionId, q.prompt, options(q), q.passageText, q.audioUrl, q.imageUrl, q.groupId, "PUBLIC");
    }

    private PublicQuestion toProPublicQuestion(UUID quizId, QuizQuestion q) {
        String audioUrl = hasText(q.audioUrl)
                ? "/ms/v1/contents/quizzes/" + quizId + "/questions/" + q.questionId + "/media/audio"
                : null;
        String imageUrl = hasText(q.imageUrl)
                ? "/ms/v1/contents/quizzes/" + quizId + "/questions/" + q.questionId + "/media/image"
                : null;
        return new PublicQuestion(
                q.questionId, q.prompt, options(q), q.passageText, audioUrl, imageUrl, q.groupId, "AUTH");
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private InternalQuestion toInternalQuestion(QuizQuestion q) {
        return new InternalQuestion(
                q.questionId,
                q.prompt,
                options(q),
                q.correctChoice,
                q.explanation,
                q.passageText,
                q.audioUrl,
                q.imageUrl,
                q.groupId
        );
    }

    private static QuizView publicView(Quiz quiz, long count) {
        return new QuizView(quiz.quizId, quiz.title, quiz.part, quiz.premium, count);
    }

    private static OwnedQuiz ownedView(Quiz quiz, long count, QuizProvenanceRecord prov) {
        return new OwnedQuiz(quiz.quizId, quiz.title, quiz.part, quiz.premium, count,
                quiz.published ? "PUBLISHED" : "DRAFT", quiz.version, toProvenanceView(prov));
    }

    private static DraftDetail draftView(Quiz quiz, List<QuizQuestion> rows, QuizProvenanceRecord prov) {
        return new DraftDetail(ownedView(quiz, rows.size(), prov), rows.stream().map(QuizController::editableQuestion).toList());
    }

    private static boolean hasValidSourceProfile(QuizProvenanceRecord prov) {
        return prov != null
                && prov.joinedSourceId() != null && !prov.joinedSourceId().isBlank()
                && prov.revision() != null && !prov.revision().isBlank()
                && prov.kind() != null && !prov.kind().isBlank()
                && prov.licenseSpdx() != null && !prov.licenseSpdx().isBlank()
                && prov.licenseTextSha256() != null && SHA256_HEX.matcher(prov.licenseTextSha256()).matches()
                && prov.approvedAt() != null;
    }

    private static ProvenanceView toProvenanceView(QuizProvenanceRecord prov) {
        if (prov == null) {
            return null;
        }
        ProvenanceSourceView source = hasValidSourceProfile(prov) ? toSourceView(prov) : null;
        boolean reviewRequired = prov.reviewedAt() == null || source == null;
        return new ProvenanceView(reviewRequired, prov.reviewedAt(), recordVersion(prov), source);
    }

    private static ProvenanceSourceView toSourceView(QuizProvenanceRecord prov) {
        String fullSourceId = prov.joinedSourceId();
        int at = fullSourceId.indexOf('@');
        String displaySourceId = at > 0 ? fullSourceId.substring(0, at) : fullSourceId;
        Boolean attributionRequired = switch (prov.attribution()) {
            case "REQUIRED" -> Boolean.TRUE;
            case "NONE" -> Boolean.FALSE;
            case null, default -> null;
        };
        SourceMetadataView metadata = prov.metadataRecorded()
                ? new SourceMetadataView(prov.name(), prov.url(), prov.retrievedAt(), prov.attributionText())
                : null;
        return new ProvenanceSourceView(
                displaySourceId,
                prov.revision(),
                prov.kind(),
                prov.licenseSpdx(),
                prov.licenseTextSha256(),
                attributionRequired,
                prov.approvedAt(),
                metadata
        );
    }

    // Short 12-hex change-detection token for client cache comparison only; not a verification mechanism.
    private static String recordVersion(QuizProvenanceRecord prov) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String input = prov.provenanceSourceId() + "|" + prov.contentHash();
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static ProvenanceStatus toProvenanceStatus(QuizProvenanceRecord prov) {
        if (prov == null) {
            return ProvenanceStatus.NONE;
        }
        if (prov.reviewedAt() == null || !hasValidSourceProfile(prov)) {
            return ProvenanceStatus.REVIEW_REQUIRED;
        }
        return ProvenanceStatus.REVIEWED;
    }

    private static QuestionInput editableQuestion(QuizQuestion q) {
        return new QuestionInput(
                q.prompt,
                q.optionA,
                q.optionB,
                q.optionC,
                q.optionD,
                q.answerPending ? "" : q.correctChoice,
                q.explanation,
                q.passageText,
                q.audioUrl,
                q.imageUrl,
                q.groupId
        );
    }

    private Map<UUID, Long> questionCounts(List<Quiz> rows) {
        var ids = rows.stream().map(quiz -> quiz.quizId).toList();
        Map<UUID, Long> counts = new HashMap<>();
        // Bound the number of SQL parameters for unpaginated catalogs.
        int batchSize = 1000;
        for (int start = 0; start < ids.size(); start += batchSize) {
            var batch = ids.subList(start, Math.min(start + batchSize, ids.size()));
            for (var count : questions.countByQuizIds(batch)) {
                counts.put(count.getQuizId(), count.getQuestionCount());
            }
        }
        return counts;
    }

    private AdminQuiz adminView(Quiz q, long count, QuizProvenanceRecord prov) {
        return new AdminQuiz(q.quizId, q.title, q.part, q.premium, count,
                q.published ? "PUBLISHED" : "DRAFT", q.version, q.ownerUserId, toProvenanceStatus(prov));
    }
}
