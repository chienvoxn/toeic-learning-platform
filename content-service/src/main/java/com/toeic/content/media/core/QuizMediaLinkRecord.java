package com.toeic.content.media.core;

import java.time.OffsetDateTime;
import java.util.UUID;

public record QuizMediaLinkRecord(
        UUID linkId,
        UUID mediaId,
        UUID quizId,
        UUID questionId,
        QuizMediaKind role,
        OffsetDateTime removedAt
) {}
