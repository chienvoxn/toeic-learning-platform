package com.toeic.content.listening;

import com.toeic.content.listening.core.MediaService;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

public final class MediaSweeper {
    private final MediaService media;

    public MediaSweeper(MediaService media) {
        this.media = media;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverOnStartup() {
        media.sweep();
    }

    @Scheduled(fixedDelayString = "${listening.sweeper-interval-seconds}",
            initialDelayString = "${listening.sweeper-interval-seconds}",
            timeUnit = java.util.concurrent.TimeUnit.SECONDS)
    public void sweep() {
        media.sweep();
    }
}
