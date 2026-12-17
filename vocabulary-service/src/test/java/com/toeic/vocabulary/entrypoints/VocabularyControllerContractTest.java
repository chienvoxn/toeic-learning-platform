package com.toeic.vocabulary.entrypoints;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.toeic.vocabulary.adapters.security.IdentityClient;
import com.toeic.vocabulary.adapters.security.TokenService;
import com.toeic.vocabulary.core.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.MethodValidationInterceptor;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class VocabularyControllerContractTest {

    @Mock private VocabularyApplicationService service;
    @Mock private IdentityClient identityClient;

    @InjectMocks private VocabularyController controller;

    private MockMvc mockMvc;

    private final UUID learnerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final TokenService.Actor actor = new TokenService.Actor(learnerId, Set.of("LEARNER"), Set.of("content:read"));

    @BeforeEach
    void setUp() {
        // Standalone MockMvc doesn't apply Spring Boot's method-validation proxy for @Validated.
        ProxyFactory proxyFactory = new ProxyFactory(controller);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(new MethodValidationInterceptor());
        mockMvc = MockMvcBuilders.standaloneSetup(proxyFactory.getProxy())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("Missing Authorization header rejects with 401 UNAUTHORIZED")
    void missingAuthHeaderRejects401() throws Exception {
        when(identityClient.requireStudyActor(null))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing bearer"));

        mockMvc.perform(get("/ms/v1/vocabulary/decks"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("Missing bearer"));
    }

    @Test
    @DisplayName("Forbidden role rejects with 403 FORBIDDEN")
    void forbiddenRoleRejects403() throws Exception {
        when(identityClient.requireStudyActor("Bearer invalid-token"))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden: User must have LEARNER, TEACHER, or ADMIN role"));

        mockMvc.perform(get("/ms/v1/vocabulary/decks")
                        .header("Authorization", "Bearer invalid-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("GET /decks returns 200 OK with list of deck summaries")
    void getDecksSuccess() throws Exception {
        when(identityClient.requireStudyActor("Bearer valid-token")).thenReturn(actor);
        VocabularyViews.DeckSummaryView summary = new VocabularyViews.DeckSummaryView(
                UUID.randomUUID(), "business-contracts", "Business & Contracts", "Desc",
                "BUSINESS", "B1-B2", 20, 15, 3, 3, 2, 3, 1, 1, false,
                "SYSTEM", false, DeckVisibility.PUBLIC, DeckStatus.ACTIVE, 0, null, null, null, null
        );
        when(service.listDecks(actor, null, VocabularyViews.DeckScope.ALL, 0, 100)).thenReturn(List.of(summary));

        mockMvc.perform(get("/ms/v1/vocabulary/decks")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].slug").value("business-contracts"))
                .andExpect(jsonPath("$[0].totalCards").value(20))
                .andExpect(jsonPath("$[0].dueCards").value(3));
    }

    @Test
    @DisplayName("GET /decks/{deckId} when missing returns 404 DECK_NOT_FOUND")
    void getDeckDetailNotFound() throws Exception {
        UUID deckId = UUID.randomUUID();
        when(identityClient.requireStudyActor("Bearer valid-token")).thenReturn(actor);
        when(service.getDeckDetail(actor, deckId))
                .thenThrow(new DeckNotFoundException("Deck not found: " + deckId));

        mockMvc.perform(get("/ms/v1/vocabulary/decks/" + deckId)
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DECK_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /decks/{deckId} with malformed UUID returns 400 VALIDATION_FAILED")
    void getDeckDetailMalformedUuidRejects400() throws Exception {
        mockMvc.perform(get("/ms/v1/vocabulary/decks/not-a-valid-uuid")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("GET /reviews/queue with non-numeric limit returns 400 VALIDATION_FAILED")
    void getStudyQueueNonNumericLimitRejects400() throws Exception {
        mockMvc.perform(get("/ms/v1/vocabulary/reviews/queue?limit=abc")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("GET /reviews/queue with malformed deckId query parameter returns 400 VALIDATION_FAILED")
    void getStudyQueueMalformedDeckIdQueryRejects400() throws Exception {
        mockMvc.perform(get("/ms/v1/vocabulary/reviews/queue?deckId=not-a-valid-uuid")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("Request validation failed"))
                .andExpect(content().string(not(containsString("not-a-valid-uuid"))));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("POST /reviews with malformed UUID in JSON returns a sanitized 400 VALIDATION_FAILED")
    void submitReviewMalformedUuidReturnsSanitized400() throws Exception {
        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"invalid-client-uuid\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("Request validation failed"))
                .andExpect(content().string(not(containsString("invalid-client-uuid"))));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("GET /reviews/queue maps internal IllegalArgumentException to a sanitized 500")
    void getStudyQueueInternalIllegalArgumentReturnsSanitized500() throws Exception {
        String internalDetail = "internal queue invariant failed";
        when(identityClient.requireStudyActor("Bearer valid-token")).thenReturn(actor);
        when(service.getStudyQueue(true, learnerId, null, 20)).thenThrow(new IllegalArgumentException(internalDetail));

        mockMvc.perform(get("/ms/v1/vocabulary/reviews/queue")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("An unexpected error occurred"))
                .andExpect(content().string(not(containsString(internalDetail))))
                .andExpect(content().string(not(containsString("IllegalArgumentException"))));
    }

    @Test
    @DisplayName("POST /reviews when card is not found returns 404 CARD_NOT_FOUND")
    void submitReviewCardNotFoundReturns404() throws Exception {
        when(identityClient.requireStudyActor("Bearer valid-token")).thenReturn(actor);
        when(service.submitReview(any(), any()))
                .thenThrow(new CardNotFoundException("Card not found: 11111111-1111-1111-1111-111111111111"));

        String payload = """
            {
              "requestId": "9f8b7c6d-5e4a-4321-8765-1234567890ab",
              "cardId": "11111111-1111-1111-1111-111111111111",
              "rating": "GOOD",
              "expectedVersion": 0
            }
            """;

        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CARD_NOT_FOUND"));
    }

    @Test
    @DisplayName("POST /reviews with missing expectedVersion rejects with 400 VALIDATION_FAILED")
    void submitReviewMissingExpectedVersionRejects400() throws Exception {
        String invalidJson = """
            {
              "requestId": "9f8b7c6d-5e4a-4321-8765-1234567890ab",
              "cardId": "c1111111-1111-4111-8111-111111111002",
              "rating": "GOOD"
            }
            """;

        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /reviews with negative expectedVersion rejects with 400 VALIDATION_FAILED")
    void submitReviewNegativeExpectedVersionRejects400() throws Exception {
        String invalidJson = """
            {
              "requestId": "9f8b7c6d-5e4a-4321-8765-1234567890ab",
              "cardId": "c1111111-1111-4111-8111-111111111002",
              "rating": "GOOD",
              "expectedVersion": -1
            }
            """;

        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /reviews with invalid rating enum rejects with 400 VALIDATION_FAILED")
    void submitReviewInvalidRatingRejects400() throws Exception {
        String invalidJson = """
            {
              "requestId": "9f8b7c6d-5e4a-4321-8765-1234567890ab",
              "cardId": "c1111111-1111-4111-8111-111111111002",
              "rating": "PERFECT",
              "expectedVersion": 0
            }
            """;

        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /reviews on stale version returns 409 STALE_VERSION")
    void submitReviewStaleVersionReturns409() throws Exception {
        when(identityClient.requireStudyActor("Bearer valid-token")).thenReturn(actor);
        when(service.submitReview(eq(learnerId), any()))
                .thenThrow(new StaleVersionException("Stale version"));

        String json = """
            {
              "requestId": "9f8b7c6d-5e4a-4321-8765-1234567890ab",
              "cardId": "c1111111-1111-4111-8111-111111111002",
              "rating": "GOOD",
              "expectedVersion": 0
            }
            """;

        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
    }

    @Test
    @DisplayName("POST /reviews on early rating returns 409 CARD_NOT_DUE")
    void submitReviewCardNotDueReturns409() throws Exception {
        when(identityClient.requireStudyActor("Bearer valid-token")).thenReturn(actor);
        when(service.submitReview(eq(learnerId), any()))
                .thenThrow(new CardNotDueException("Card is not due yet"));

        String json = """
            {
              "requestId": "9f8b7c6d-5e4a-4321-8765-1234567890ab",
              "cardId": "c1111111-1111-4111-8111-111111111002",
              "rating": "GOOD",
              "expectedVersion": 1
            }
            """;

        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CARD_NOT_DUE"));
    }

    @Test
    @DisplayName("POST /reviews on reused requestId with payload mismatch returns 409 REQUEST_ID_PAYLOAD_MISMATCH")
    void submitReviewPayloadMismatchReturns409() throws Exception {
        when(identityClient.requireStudyActor("Bearer valid-token")).thenReturn(actor);
        when(service.submitReview(eq(learnerId), any()))
                .thenThrow(new RequestIdPayloadMismatchException("Payload mismatch"));

        String json = """
            {
              "requestId": "9f8b7c6d-5e4a-4321-8765-1234567890ab",
              "cardId": "c1111111-1111-4111-8111-111111111002",
              "rating": "GOOD",
              "expectedVersion": 0
            }
            """;

        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REQUEST_ID_PAYLOAD_MISMATCH"));
    }

    @Test
    @DisplayName("POST /reviews success returns 200 OK with complete contract schema")
    void submitReviewSuccess() throws Exception {
        UUID reviewId = UUID.randomUUID();
        UUID cardId = UUID.fromString("c1111111-1111-4111-8111-111111111002");
        UUID reqId = UUID.fromString("9f8b7c6d-5e4a-4321-8765-1234567890ab");
        Instant now = Instant.parse("2026-11-29T00:00:00Z");

        when(identityClient.requireStudyActor("Bearer valid-token")).thenReturn(actor);
        VocabularyViews.SubmitReviewResponse response = new VocabularyViews.SubmitReviewResponse(
                reviewId, reqId, cardId, ReviewRating.GOOD,
                CardLearningState.NEW, CardLearningState.REVIEW,
                1, 86400L, "1 ngày", new BigDecimal("2.50"), 1,
                now.plusSeconds(86400), now, 1L, false
        );
        when(service.submitReview(eq(learnerId), any())).thenReturn(response);

        String json = """
            {
              "requestId": "9f8b7c6d-5e4a-4321-8765-1234567890ab",
              "cardId": "c1111111-1111-4111-8111-111111111002",
              "rating": "GOOD",
              "expectedVersion": 0
            }
            """;

        mockMvc.perform(post("/ms/v1/vocabulary/reviews")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewId").value(reviewId.toString()))
                .andExpect(jsonPath("$.rating").value("GOOD"))
                .andExpect(jsonPath("$.previousState").value("NEW"))
                .andExpect(jsonPath("$.newState").value("REVIEW"))
                .andExpect(jsonPath("$.intervalDays").value(1))
                .andExpect(jsonPath("$.intervalDurationSeconds").value(86400))
                .andExpect(jsonPath("$.humanIntervalLabel").value("1 ngày"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.idempotentReplay").value(false));
    }

    @Test
    @DisplayName("GET /reviews/history with negative page returns 400 VALIDATION_FAILED")
    void getReviewHistoryNegativePageReturns400() throws Exception {
        mockMvc.perform(get("/ms/v1/vocabulary/reviews/history?page=-1")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(identityClient, service);
    }

    @Test
    @DisplayName("GET /reviews/history with page > 100000 returns 400 VALIDATION_FAILED")
    void getReviewHistoryPageAboveLimitReturns400() throws Exception {
        mockMvc.perform(get("/ms/v1/vocabulary/reviews/history?page=100001")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(identityClient, service);
    }

    @Test
    @DisplayName("GET /reviews/history with Integer.MAX_VALUE page returns 400 VALIDATION_FAILED")
    void getReviewHistoryPageMaxIntReturns400() throws Exception {
        mockMvc.perform(get("/ms/v1/vocabulary/reviews/history?page=" + Integer.MAX_VALUE)
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(identityClient, service);
    }
}
