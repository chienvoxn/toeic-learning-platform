package com.toeic.content.listening.core;

import java.time.Instant;
import java.util.UUID;

public record Lesson(UUID id, UUID owner, String scope, LessonAccessPort.LessonPlaybackState status,
                     Metadata metadata, Source source, UUID linkedQuizId, Instant rightsConfirmedAt,
                     long version, Instant createdAt, Instant updatedAt, Instant publishedAt) {
    public static final String PRIVATE = "PRIVATE";
    public static final String CATALOG = "CATALOG";

    public enum SourceType { UPLOAD, YOUTUBE }

    public record Metadata(String title, String description, String topic, String level) {}

    public record Source(SourceType type, UUID mediaId, String youtubeVideoId,
                         YoutubeVideoStatusChecker.Result youtubeStatus, Instant checkedAt) {}

    public record Segment(Integer startMs, Integer endMs, String text) {}
}
