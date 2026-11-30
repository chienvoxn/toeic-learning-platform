package com.toeic.content.listening;

import com.toeic.content.listening.core.MediaService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

public final class MediaSweeper {
    private static final Logger LOG = LoggerFactory.getLogger(MediaSweeper.class);
    private final MediaService media;

    public MediaSweeper(MediaService media) {
        this.media = media;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverOnStartup() {
        try {
            media.sweep();
        } catch (RuntimeException e) {
            LOG.warn("Listening media startup recovery failed. The scheduled sweep will retry.");
        }
    }

    @Scheduled(fixedDelayString = "${listening.sweeper-interval-seconds}",
            initialDelayString = "${listening.sweeper-interval-seconds}",
            timeUnit = java.util.concurrent.TimeUnit.SECONDS)
    public void sweep() {
        media.sweep();
    }
}
