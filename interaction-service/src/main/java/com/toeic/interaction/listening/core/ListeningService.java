package com.toeic.interaction.listening.core;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ListeningService {
    public static final int PAGE_SIZE = 20;

    private final ListeningProgressRepository progress;
    private final ListeningNoteRepository notes;
    private final LessonAccessPort lessonAccess;
    private final Clock clock;

    @Autowired
    public ListeningService(
            ListeningProgressRepository progress,
            ListeningNoteRepository notes,
            LessonAccessPort lessonAccess) {
        this(progress, notes, lessonAccess, Clock.systemUTC());
    }

    public ListeningService(
            ListeningProgressRepository progress,
            ListeningNoteRepository notes,
            LessonAccessPort lessonAccess,
            Clock clock) {
        this.progress = Objects.requireNonNull(progress);
        this.notes = Objects.requireNonNull(notes);
        this.lessonAccess = Objects.requireNonNull(lessonAccess);
        this.clock = Objects.requireNonNull(clock);
    }

    public ListeningProgress upsertProgress(
            UUID userId,
            UUID lessonId,
            BigDecimal lastPositionMs,
            BigDecimal maxPositionMs,
            BigDecimal playbackRate,
            Boolean ended) {
        int clampedLast = ListeningProgress.clampPosition(lastPositionMs);
        int clampedMax = ListeningProgress.clampPosition(maxPositionMs);
        BigDecimal clampedRate = ListeningProgress.clampRate(playbackRate);
        boolean completed = Boolean.TRUE.equals(ended);
        lessonAccess.requireAccessible(userId, lessonId);
        return progress.upsert(userId, lessonId, clampedLast, clampedMax, completed, clampedRate, Instant.now(clock));
    }

    public ListeningProgress getProgress(UUID userId, UUID lessonId) {
        lessonAccess.requireAccessible(userId, lessonId);
        return progress.find(userId, lessonId)
                .orElseThrow(() -> ListeningException.notFound("Listening progress not found"));
    }

    public PageResult<ListeningProgress> myProgress(UUID userId, int page) {
        if (page < 0) {
            throw ListeningException.validationFailed("page", "page must be >= 0");
        }
        return progress.findByUser(userId, page, PAGE_SIZE);
    }

    public List<ListeningNote> listNotes(UUID userId, UUID lessonId) {
        lessonAccess.requireAccessible(userId, lessonId);
        return notes.findByLesson(userId, lessonId);
    }

    public ListeningNote createNote(UUID userId, UUID lessonId, Long positionMs, String body) {
        Integer validatedPosition = ListeningNote.validatePositionMs(positionMs);
        String trimmedBody = ListeningNote.validateAndTrimBody(body);
        lessonAccess.requireAccessible(userId, lessonId);
        return notes.create(
                userId,
                lessonId,
                validatedPosition,
                trimmedBody,
                Instant.now(clock),
                ListeningNote.MAX_NOTES_PER_LESSON,
                ListeningNote.MAX_NOTES_PER_USER);
    }

    public ListeningNote updateNote(
            UUID userId,
            UUID noteId,
            long expectedVersion,
            Long positionMs,
            String body) {
        if (expectedVersion < 0) {
            throw ListeningException.validationFailed("version", "version must be >= 0");
        }
        Integer validatedPosition = ListeningNote.validatePositionMs(positionMs);
        String trimmedBody = ListeningNote.validateAndTrimBody(body);
        return notes.update(userId, noteId, expectedVersion, validatedPosition, trimmedBody, Instant.now(clock));
    }

    public void deleteNote(UUID userId, UUID noteId) {
        if (!notes.delete(userId, noteId)) {
            throw ListeningException.notFound("Listening note not found");
        }
    }
}
