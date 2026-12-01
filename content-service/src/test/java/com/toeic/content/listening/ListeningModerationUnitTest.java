package com.toeic.content.listening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.toeic.content.listening.core.Lesson;
import com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState;
import com.toeic.content.listening.core.LessonRepository;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.MediaRepository;
import com.toeic.content.listening.core.MediaRepository.StorageUsage;
import com.toeic.content.listening.core.MediaSettings;
import com.toeic.content.listening.core.MediaStorage;
import com.toeic.content.listening.core.ModerationRepository;
import com.toeic.content.listening.core.ModerationRepository.ReasonCode;
import com.toeic.content.listening.core.ModerationService;
import com.toeic.content.listening.core.ModerationService.QuotaUpdate;
import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ListeningModerationUnitTest {
    private final LessonRepository lessons = mock(LessonRepository.class);
    private final MediaRepository media = mock(MediaRepository.class);
    private final ModerationRepository moderation = mock(ModerationRepository.class);
    private final MediaStorage storage = mock(MediaStorage.class);
    private final MediaSettings mediaSettings = new MediaSettings(
            new com.toeic.content.listening.core.MediaQuota.Limits(2, 1024, 2048),
            new com.toeic.content.listening.core.MediaQuota.Limits(5, 4096, 8192),
            1_000_000L, 100L, java.time.Duration.ofMinutes(15), java.time.Duration.ofSeconds(300),
            java.time.Duration.ofSeconds(10), java.time.Duration.ofSeconds(120), 5, 20);
    private final ListeningTestFixtures.TestClock clock = new ListeningTestFixtures.TestClock();
    private final ModerationService service = new ModerationService(
            lessons, media, moderation, storage, mediaSettings, clock);

    @Test
    void takedownRejectsMissingReasonAndLongNote() {
        UUID actor = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();

        assertThatThrownBy(() -> service.takedown(actor, lessonId, 0, null, "ok"))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("VALIDATION_FAILED"));

        String tooLong = "a".repeat(501);
        assertThatThrownBy(() -> service.takedown(actor, lessonId, 0, ReasonCode.ABUSE, tooLong))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    void takedownAndRestoreEnforceStateMachineAndVersion() {
        UUID actor = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        Lesson takenDown = lesson(lessonId, LessonPlaybackState.TAKEN_DOWN, 2L);
        when(lessons.findById(lessonId, true)).thenReturn(Optional.of(takenDown));

        assertThatThrownBy(() -> service.takedown(actor, lessonId, 2L, ReasonCode.COPYRIGHT, null))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("INVALID_STATE"));

        assertThatThrownBy(() -> service.restore(actor, lessonId, 1L))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("STALE_VERSION"));

        Lesson published = lesson(lessonId, LessonPlaybackState.PUBLISHED, 1L);
        when(lessons.findById(lessonId, true)).thenReturn(Optional.of(published));
        assertThatThrownBy(() -> service.restore(actor, lessonId, 1L))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("INVALID_STATE"));

        verify(moderation, never()).insert(any());
    }

    @Test
    void quotaUpdateValidatesBounds() {
        UUID actor = UUID.randomUUID();
        UUID target = UUID.randomUUID();

        assertThatThrownBy(() -> service.updateUserQuota(actor, target,
                new QuotaUpdate(true, -1, false, null, false, null)))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("VALIDATION_FAILED"));

        assertThatThrownBy(() -> service.updateUserQuota(actor, target,
                new QuotaUpdate(true, 10_001, false, null, false, null)))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("VALIDATION_FAILED"));

        assertThatThrownBy(() -> service.updateUserQuota(actor, target,
                new QuotaUpdate(false, null, true, 0L, false, null)))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("VALIDATION_FAILED"));

        assertThatThrownBy(() -> service.updateUserQuota(actor, target,
                new QuotaUpdate(false, null, false, null, true, mediaSettings.globalCapBytes() + 1)))
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> assertThat(((ListeningException) ex).code()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    void storageStatusMapsIoExceptionTo503() throws IOException {
        when(media.storageUsage(mediaSettings.purgeMaxAttempts()))
                .thenReturn(new StorageUsage(100L, 0L, 0L, 0L));
        when(storage.usableSpace()).thenThrow(new IOException("disk offline"));

        assertThatThrownBy(service::storageStatus)
                .isInstanceOf(ListeningException.class)
                .satisfies(ex -> {
                    var le = (ListeningException) ex;
                    assertThat(le.status()).isEqualTo(503);
                    assertThat(le.code()).isEqualTo("STORAGE_UNAVAILABLE");
                });
    }

    private static Lesson lesson(UUID id, LessonPlaybackState status, long version) {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        return new Lesson(id, UUID.randomUUID(), Lesson.CATALOG, status,
                new Lesson.Metadata("Title", null, null, null),
                new Lesson.Source(Lesson.SourceType.YOUTUBE, null, "aBcD_123-Xy", null, null),
                null, now, version, now, now, null);
    }
}
