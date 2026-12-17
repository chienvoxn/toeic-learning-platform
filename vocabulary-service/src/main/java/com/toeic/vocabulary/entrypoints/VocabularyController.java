package com.toeic.vocabulary.entrypoints;

import com.toeic.vocabulary.adapters.security.IdentityClient;
import com.toeic.vocabulary.adapters.security.TokenService;
import com.toeic.vocabulary.core.AdminModerationService;
import com.toeic.vocabulary.core.CardManagementService;
import com.toeic.vocabulary.core.DeckCsvService;
import com.toeic.vocabulary.core.DeckManagementService;
import com.toeic.vocabulary.core.DeckManagementService.LifecycleAction;
import com.toeic.vocabulary.core.DeckStatus;
import com.toeic.vocabulary.core.VocabularyApplicationService;
import com.toeic.vocabulary.core.VocabularyViews;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/ms/v1/vocabulary")
@Validated
public class VocabularyController {

    private final VocabularyApplicationService applicationService;
    private final IdentityClient identityClient;
    private final DeckManagementService deckManagement;
    private final CardManagementService cardManagement;
    private final AdminModerationService adminModeration;
    private final DeckCsvService deckCsv;

    public VocabularyController(VocabularyApplicationService applicationService, IdentityClient identityClient,
                                DeckManagementService deckManagement, CardManagementService cardManagement,
                                AdminModerationService adminModeration, DeckCsvService deckCsv) {
        this.applicationService = applicationService;
        this.identityClient = identityClient;
        this.deckManagement = deckManagement;
        this.cardManagement = cardManagement;
        this.adminModeration = adminModeration;
        this.deckCsv = deckCsv;
    }

    @GetMapping("/lookup")
    public ResponseEntity<VocabularyViews.LookupCardView> lookup(
            @RequestParam(value = "word", required = false) String word,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireLearner(authHeader);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(applicationService.lookup(actor.userId(), word));
    }

    @PostMapping("/saved-cards")
    public ResponseEntity<VocabularyViews.SavedCardView> saveCard(
            @Valid @RequestBody VocabularyViews.SaveCardRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireLearner(authHeader);
        var result = applicationService.saveCard(actor.userId(), request.cardId());
        return ResponseEntity.status(result.created() ? 201 : 200)
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(result.card());
    }

    @GetMapping("/decks")
    public List<VocabularyViews.DeckSummaryView> getDecks(
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "ALL") VocabularyViews.DeckScope scope,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return applicationService.listDecks(actor, category, scope, page, size);
    }

    @GetMapping("/decks/{deckId}")
    public ResponseEntity<VocabularyViews.DeckDetailView> getDeckDetail(
            @PathVariable UUID deckId,
            @RequestParam(required = false, defaultValue = "false") boolean includeDeleted,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return withVersion(includeDeleted
                ? applicationService.getDeckDetail(actor, deckId, true)
                : applicationService.getDeckDetail(actor, deckId));
    }

    @PostMapping("/decks")
    public ResponseEntity<VocabularyViews.DeckDetailView> createDeck(
            @RequestBody VocabularyViews.DeckMetadata request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        var response = deckManagement.create(identityClient.requireStudyActor(authHeader), request);
        return ResponseEntity.status(201).eTag(etag(response)).body(response);
    }

    @GetMapping("/decks/mine")
    public List<VocabularyViews.DeckSummaryView> getMine(
            @RequestParam(required = false) DeckStatus status,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        return deckManagement.mine(identityClient.requireStudyActor(authHeader), status);
    }

    @PatchMapping("/decks/{deckId}")
    public ResponseEntity<VocabularyViews.DeckDetailView> editDeck(
            @PathVariable UUID deckId,
            @RequestBody VocabularyViews.DeckMetadata request,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String match,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        return withVersion(deckManagement.edit(identityClient.requireStudyActor(authHeader), deckId, match, request));
    }

    @PostMapping("/decks/{deckId}/publish")
    public ResponseEntity<VocabularyViews.DeckDetailView> publish(
            @PathVariable UUID deckId,
            @RequestBody(required = false) VocabularyViews.PublishDeckRequest request,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String match,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        return withVersion(deckManagement.transition(identityClient.requireStudyActor(authHeader),
                deckId, match, LifecycleAction.PUBLISH, request));
    }

    @PostMapping("/decks/{deckId}/{action:unpublish|archive|unarchive|restore}")
    public ResponseEntity<VocabularyViews.DeckDetailView> transition(
            @PathVariable UUID deckId, @PathVariable String action,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String match,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        return withVersion(deckManagement.transition(identityClient.requireStudyActor(authHeader), deckId, match,
                LifecycleAction.valueOf(action.toUpperCase(java.util.Locale.ROOT)), null));
    }

    @DeleteMapping("/decks/{deckId}")
    public ResponseEntity<Void> deleteDeck(
            @PathVariable UUID deckId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String match,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        deckManagement.transition(identityClient.requireStudyActor(authHeader), deckId, match, LifecycleAction.DELETE, null);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/decks/{deckId}/cards")
    public ResponseEntity<VocabularyViews.FlashcardDetailView> createCard(
            @PathVariable UUID deckId,
            @RequestBody VocabularyViews.CardInput request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        var result = cardManagement.createCard(identityClient.requireStudyActor(authHeader), deckId, request);
        return ResponseEntity.status(201).eTag("\"" + result.contentVersion() + "\"").body(result.card());
    }

    @PatchMapping("/decks/{deckId}/cards/{cardId}")
    public ResponseEntity<VocabularyViews.FlashcardDetailView> editCard(
            @PathVariable UUID deckId,
            @PathVariable UUID cardId,
            @RequestBody VocabularyViews.CardInput request,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String match,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        var result = cardManagement.editCard(identityClient.requireStudyActor(authHeader), deckId, cardId, match, request);
        return ResponseEntity.ok().eTag("\"" + result.contentVersion() + "\"").body(result.card());
    }

    @DeleteMapping("/decks/{deckId}/cards/{cardId}")
    public ResponseEntity<Void> deleteCard(
            @PathVariable UUID deckId,
            @PathVariable UUID cardId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        cardManagement.deleteCard(identityClient.requireStudyActor(authHeader), deckId, cardId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/decks/{deckId}/cards/{cardId}/restore")
    public ResponseEntity<VocabularyViews.FlashcardDetailView> restoreCard(
            @PathVariable UUID deckId,
            @PathVariable UUID cardId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        var result = cardManagement.restoreCard(identityClient.requireStudyActor(authHeader), deckId, cardId);
        return ResponseEntity.ok().eTag("\"" + result.contentVersion() + "\"").body(result.card());
    }

    @PutMapping("/decks/{deckId}/cards/order")
    public List<VocabularyViews.FlashcardDetailView> reorderCards(
            @PathVariable UUID deckId,
            @RequestBody VocabularyViews.ReorderCardsRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        return cardManagement.reorderCards(identityClient.requireStudyActor(authHeader), deckId, request);
    }

    public record CopyDeckRequest(String title) {}

    @PostMapping("/decks/{deckId}/copy")
    public ResponseEntity<VocabularyViews.DeckDetailView> copyDeck(
            @PathVariable UUID deckId,
            @RequestBody(required = false) CopyDeckRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        var actor = identityClient.requireStudyActor(authHeader);
        var response = deckManagement.copy(actor, deckId, request != null ? request.title() : null);
        return ResponseEntity.status(201).eTag(etag(response)).body(response);
    }

    @GetMapping("/decks/{deckId}/export.csv")
    public ResponseEntity<byte[]> exportDeckCsv(
            @PathVariable UUID deckId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        var actor = identityClient.requireStudyActor(authHeader);
        var result = deckCsv.exportCsv(actor, deckId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(result.filename()).build().toString())
                .body(result.content());
    }

    @PostMapping(value = "/decks/{deckId}/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public DeckCsvService.CsvImportResult importDeckCsv(
            @PathVariable UUID deckId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "mode", defaultValue = "APPEND") String mode,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) throws IOException {
        var actor = identityClient.requireStudyActor(authHeader);
        return deckCsv.importCsv(actor, deckId, mode, ifMatch == null ? null : parseIfMatch(ifMatch), file.getBytes());
    }

    private static String etag(VocabularyViews.DeckDetailView response) {
        return "\"" + response.deck().version() + "\"";
    }

    private static ResponseEntity<VocabularyViews.DeckDetailView> withVersion(VocabularyViews.DeckDetailView response) {
        return ResponseEntity.ok().eTag(etag(response)).body(response);
    }

    @GetMapping("/reviews/queue")
    public VocabularyViews.StudyQueueView getStudyQueue(
            @RequestParam(required = false) UUID deckId,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "limit must be at least 1")
            @Max(value = 50, message = "limit must be at most 50") int limit,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return applicationService.getStudyQueue(actor.hasRole("LEARNER"), actor.userId(), deckId, limit);
    }

    @PostMapping("/reviews")
    public VocabularyViews.SubmitReviewResponse submitReview(
            @Valid @RequestBody VocabularyViews.SubmitReviewRequest request,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return applicationService.submitReview(actor.userId(), request);
    }

    @GetMapping("/progress/me")
    public VocabularyViews.LearnerVocabularyProgressView getLearnerProgress(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return applicationService.getLearnerProgress(actor.hasRole("LEARNER"), actor.userId());
    }

    @GetMapping("/reviews/history")
    public VocabularyViews.ReviewHistoryPageView getReviewHistory(
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be non-negative")
            @Max(value = 100000, message = "page must be at most 100000") int page,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "size must be at least 1")
            @Max(value = 50, message = "size must be at most 50") int size,
            @RequestParam(required = false) UUID deckId,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return applicationService.getReviewHistory(actor.hasRole("LEARNER"), actor.userId(), deckId, page, size);
    }

    @GetMapping("/admin/decks")
    public VocabularyViews.AdminDeckPageView listAdminDecks(
            @RequestParam(defaultValue = "PUBLIC") String scope,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return adminModeration.listDecks(actor, scope, status, q, page, size);
    }

    @GetMapping("/admin/decks/{deckId}")
    public VocabularyViews.DeckDetailView getAdminDeckDetail(
            @PathVariable UUID deckId,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return adminModeration.getDeckDetail(actor, deckId);
    }

    @PostMapping("/admin/decks/{deckId}/remove")
    public VocabularyViews.AdminDeckSummaryView removeDeck(
            @PathVariable UUID deckId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestBody(required = false) VocabularyViews.AdminRemoveDeckRequest request,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return adminModeration.removeDeck(actor, deckId, parseIfMatch(ifMatch), request);
    }

    @PostMapping("/admin/decks/{deckId}/restore")
    public VocabularyViews.AdminDeckSummaryView restoreDeckByAdmin(
            @PathVariable UUID deckId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestBody(required = false) VocabularyViews.AdminRestoreDeckRequest request,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return adminModeration.restoreDeck(actor, deckId, parseIfMatch(ifMatch), request);
    }

    @GetMapping("/admin/decks/{deckId}/audit")
    public List<VocabularyViews.DeckAuditEntryView> getDeckAudit(
            @PathVariable UUID deckId,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return adminModeration.getAudit(actor, deckId);
    }

    @GetMapping("/admin/usage")
    public VocabularyViews.AdminUserUsageView getUserUsage(
            @RequestParam(required = false) UUID userId,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return adminModeration.getUsage(actor, userId);
    }

    private static long parseIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new com.toeic.vocabulary.core.DeckOperationException(400, "VALIDATION_ERROR", "If-Match header is required");
        }
        try {
            return Long.parseLong(ifMatch.replace("\"", "").trim());
        } catch (NumberFormatException ex) {
            throw new com.toeic.vocabulary.core.DeckOperationException(400, "VALIDATION_ERROR", "Invalid If-Match header");
        }
    }
}
