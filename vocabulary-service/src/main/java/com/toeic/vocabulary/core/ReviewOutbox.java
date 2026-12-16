package com.toeic.vocabulary.core;

import java.util.UUID;

public interface ReviewOutbox {
    void append(UUID progressId, ReviewCompletedEvent event);
}
