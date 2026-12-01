package com.toeic.interaction.listening.core;

public record ExerciseSettings(int attemptsPerHour, int maxSubmittedPerLesson, int attemptTtlHours) {
    public ExerciseSettings {
        if (attemptsPerHour <= 0 || maxSubmittedPerLesson <= 0 || attemptTtlHours <= 0) {
            throw new IllegalArgumentException("Listening exercise limits and TTL must be positive");
        }
        if (maxSubmittedPerLesson < attemptsPerHour) {
            throw new IllegalArgumentException("Listening exercise retention must cover the hourly attempt limit");
        }
    }
}
