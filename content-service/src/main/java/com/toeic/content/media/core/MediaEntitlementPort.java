package com.toeic.content.media.core;

import java.util.UUID;

@FunctionalInterface
public interface MediaEntitlementPort {
    boolean canReadPremiumMedia(UUID userId, UUID quizId);
}
