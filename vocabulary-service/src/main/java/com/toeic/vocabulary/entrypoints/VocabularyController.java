package com.toeic.vocabulary.entrypoints;

import com.toeic.vocabulary.adapters.security.IdentityClient;
import com.toeic.vocabulary.adapters.security.TokenService;
import com.toeic.vocabulary.core.CardManagementService;
import com.toeic.vocabulary.core.DeckManagementService;
import com.toeic.vocabulary.core.DeckManagementService.LifecycleAction;
import com.toeic.vocabulary.core.DeckStatus;
import com.toeic.vocabulary.core.VocabularyApplicationService;
import com.toeic.vocabulary.core.VocabularyViews;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/ms/v1/vocabulary")
@Validated
public class VocabularyController {

    private final VocabularyApplicationService applicationService;
    private final IdentityClient identityClient;
    private final DeckManagementService deckManagement;
    private final CardManagementService cardManagement;

    public VocabularyController(VocabularyApplicationService applicationService, IdentityClient identityClient,
                                DeckManagementService deckManagement, CardManagementService cardManagement) {
        this.applicationService = applicationService;
        this.identityClient = identityClient;
        this.deckManagement = deckManagement;
        this.cardManagement = cardManagement;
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
}
