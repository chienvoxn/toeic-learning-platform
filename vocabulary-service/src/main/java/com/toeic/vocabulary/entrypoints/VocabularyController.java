package com.toeic.vocabulary.entrypoints;

import com.toeic.vocabulary.adapters.security.IdentityClient;
import com.toeic.vocabulary.adapters.security.TokenService;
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

    public VocabularyController(VocabularyApplicationService applicationService, IdentityClient identityClient) {
        this.applicationService = applicationService;
        this.identityClient = identityClient;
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
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return applicationService.getDeckSummaries(actor.hasRole("LEARNER"), actor.userId(), category);
    }

    @GetMapping("/decks/{deckId}")
    public VocabularyViews.DeckDetailView getDeckDetail(
            @PathVariable UUID deckId,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        TokenService.Actor actor = identityClient.requireStudyActor(authHeader);
        return applicationService.getDeckDetail(actor.hasRole("LEARNER"), actor.userId(), deckId);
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
