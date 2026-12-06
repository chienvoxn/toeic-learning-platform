package com.toeic.content.media.core;

public enum QuizMediaKind {
    AUDIO,
    IMAGE;

    public static QuizMediaKind fromValidatorKind(MediaValidators.Kind kind) {
        return switch (kind) {
            case MP3, WAV -> AUDIO;
            case JPEG, PNG, WEBP -> IMAGE;
        };
    }
}
