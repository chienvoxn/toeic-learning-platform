package com.toeic.content.listening.core;

import com.toeic.content.listening.core.MediaRecord.Status;
import java.util.UUID;

public final class MediaPlayback {
    private final MediaService mediaService;
    private final MediaRepository repository;
    private final LessonAccessPort lessons;

    public MediaPlayback(MediaService mediaService, MediaRepository repository, LessonAccessPort lessons) {
        this.mediaService = mediaService;
        this.repository = repository;
        this.lessons = lessons;
    }

    public void requirePreview(UUID owner, UUID id) {
        MediaRecord media = mediaService.owned(owner, id);
        if (lessons.findLiveLessonByMedia(id).isPresent()) {
            throw new ListeningException(409, "MEDIA_ATTACHED", "Media is attached to a lesson");
        }
        if (media.status() != Status.READY) {
            throw unavailable();
        }
    }

    public MediaRecord requireStream(UUID owner, UUID id) {
        MediaRecord media = repository.find(id, false)
                .filter(candidate -> candidate.status() == Status.READY && candidate.owner().equals(owner))
                .orElseThrow(MediaPlayback::unavailable);
        if (lessons.findLiveLessonByMedia(id).isPresent()) {
            throw unavailable();
        }
        return media;
    }

    public static ListeningException unavailable() {
        return new ListeningException(410, "MEDIA_UNAVAILABLE", "Media is no longer available");
    }
}
