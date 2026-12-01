package com.toeic.content.listening.core;

import com.toeic.content.listening.core.MediaRecord.Status;
import com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState;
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

    public MediaRecord requireLessonStream(UUID viewer, UUID mediaId, UUID lessonId, boolean draftPreview) {
        var binding = lessons.playbackBinding(lessonId).orElseThrow(MediaPlayback::invalid);
        boolean catalog = Lesson.CATALOG.equals(binding.scope());
        if (draftPreview ? !catalog || !viewer.equals(binding.owner())
                : !catalog && !(Lesson.PRIVATE.equals(binding.scope()) && viewer.equals(binding.owner()))) {
            throw invalid();
        }
        if (!mediaId.equals(binding.mediaId())) {
            if (catalog && repository.find(mediaId, false)
                    .filter(media -> media.status() == Status.DELETED && binding.owner().equals(media.owner()))
                    .isPresent()) {
                throw unavailable();
            }
            throw invalid();
        }
        var requiredStatus = draftPreview ? LessonPlaybackState.DRAFT : LessonPlaybackState.PUBLISHED;
        if (binding.status() != requiredStatus) {
            throw new ListeningException(410, "LESSON_UNAVAILABLE", "Listening lesson is no longer available");
        }
        return repository.find(mediaId, false)
                .filter(media -> media.status() == Status.READY && binding.owner().equals(media.owner()))
                .orElseThrow(MediaPlayback::unavailable);
    }

    public static ListeningException invalid() {
        return new ListeningException(401, "PLAYBACK_CREDENTIAL_INVALID", "Playback credential is invalid");
    }

    public static ListeningException unavailable() {
        return new ListeningException(410, "MEDIA_UNAVAILABLE", "Media is no longer available");
    }
}
