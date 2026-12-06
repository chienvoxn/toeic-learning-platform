package com.toeic.content.media.core;

import java.util.UUID;

public record QuestionMediaReference(
        UUID quizId,
        UUID questionId,
        QuizMediaKind role,
        String rawUrl
) {}
