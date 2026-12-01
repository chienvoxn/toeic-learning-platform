package com.toeic.content.listening;

import static com.toeic.content.listening.core.Lesson.CATALOG;
import static com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState.*;
import static com.toeic.content.listening.core.LessonService.Transition.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.toeic.content.listening.core.Lesson;
import com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState;
import com.toeic.content.listening.core.LessonRepository;
import com.toeic.content.listening.core.LessonService;
import com.toeic.content.listening.core.LessonService.Transition;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

class ListeningCatalogUnitTest {
    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");
    private static final Lesson.Metadata VALID = new Lesson.Metadata("Practice", null, "TRAVEL", "BEGINNER");
    private final UUID owner = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();
    private final LessonRepository repository = mock(LessonRepository.class);
    private final TransactionOperations tx = TransactionOperations.withoutTransaction();
    private final LessonService service = new LessonService(repository, null, null, null,
            ignored -> new YoutubeVideoStatusChecker.Result(true, null), true, 50, 200, 20,
            tx, tx, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void validatesMetadataAndCatalogFiltersInTheApplicationLayer() {
        var topic = new Lesson.Metadata("Practice", null, "OTHER_TOPIC", "BEGINNER");
        var level = new Lesson.Metadata("Practice", null, "OFFICE", "OTHER_LEVEL");
        expectError(() -> service.create(owner, CATALOG, true, topic, "UPLOAD", UUID.randomUUID(), null),
                400, "VALIDATION_FAILED", "topic");
        expectError(() -> service.create(owner, CATALOG, true, level, "UPLOAD", UUID.randomUUID(), null),
                400, "VALIDATION_FAILED", "level");
        expectError(() -> service.catalog("OTHER_TOPIC", null, null, null, 0), 400, "VALIDATION_FAILED", "topic");
        expectError(() -> service.catalog(null, "OTHER_LEVEL", null, null, 0), 400, "VALIDATION_FAILED", "level");
        verifyNoInteractions(repository);
    }

    @Test
    void enforcesAllCatalogTransitionPairs() {
        var required = Map.of(PUBLISH, DRAFT, ARCHIVE, PUBLISHED, RESTORE, ARCHIVED);
        var target = Map.of(PUBLISH, PUBLISHED, ARCHIVE, ARCHIVED, RESTORE, PUBLISHED);
        for (Transition action : Transition.values()) {
            for (LessonPlaybackState status : List.of(DRAFT, PUBLISHED, ARCHIVED)) {
                when(repository.findOwned(owner, id, true)).thenReturn(Optional.of(lesson(status, null)));
                if (status == required.get(action)) {
                    var result = service.transition(owner, id, 0L, action, true);
                    assertThat(result.status()).isEqualTo(target.get(action));
                    assertThat(result.version()).isEqualTo(1);
                } else {
                    expectError(() -> service.transition(owner, id, 0L, action, true), 409, "INVALID_STATE", null);
                }
            }
            when(repository.findOwned(owner, id, true)).thenReturn(Optional.of(lesson(TAKEN_DOWN, null)));
            expectError(() -> service.transition(owner, id, 0L, action, true), 404, "NOT_FOUND", null);
        }
    }

    @Test
    void publishRequiresQuizToBeEligibleAndCanPublishWithoutQuiz() {
        UUID quiz = UUID.randomUUID();
        when(repository.findOwned(owner, id, true)).thenReturn(Optional.of(lesson(DRAFT, quiz)));
        when(repository.linkedQuiz(owner, quiz, true)).thenReturn(Optional.empty());
        expectError(() -> service.transition(owner, id, 0L, PUBLISH, true), 409, "LINKED_QUIZ_INVALID", null);
        when(repository.linkedQuiz(owner, quiz, true))
                .thenReturn(Optional.of(new LessonRepository.LinkedQuiz(quiz, "Listening Part 4", 4)));
        when(repository.linkedQuiz(owner, quiz, false))
                .thenReturn(Optional.of(new LessonRepository.LinkedQuiz(quiz, "Listening Part 4", 4)));
        assertThat(service.transition(owner, id, 0L, PUBLISH, true).linkedQuiz().quizId()).isEqualTo(quiz);
        when(repository.findOwned(owner, id, true)).thenReturn(Optional.of(lesson(DRAFT, null)));
        assertThat(service.transition(owner, id, 0L, PUBLISH, true).linkedQuiz()).isNull();
    }

    private Lesson lesson(LessonPlaybackState state, UUID quiz) {
        var source = new Lesson.Source(Lesson.SourceType.YOUTUBE, null, "aBcD_123-Xy",
                new YoutubeVideoStatusChecker.Result(true, null), NOW);
        return new Lesson(id, owner, CATALOG, state, VALID, source, quiz, NOW, 0, NOW, NOW,
                state == DRAFT ? null : NOW);
    }

    private static void expectError(Supplier<?> call, int status, String code, String field) {
        assertThatThrownBy(call::get).isInstanceOfSatisfying(ListeningException.class, error -> {
            assertThat(error.status()).isEqualTo(status);
            assertThat(error.code()).isEqualTo(code);
            if (field != null) {
                assertThat(error.details().get("field")).isEqualTo(field);
            }
        });
    }
}
