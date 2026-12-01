package com.toeic.content.listening.core;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ExerciseQuestion(UUID questionId, int position, String prompt, Map<String, String> options,
                               String correctChoice, String explanation, Integer startMs, Integer endMs) {
    public static final int MAX_QUESTIONS = 30;

    @Override
    public String toString() {
        return "ExerciseQuestion[questionId=" + questionId + ", position=" + position + "]";
    }

    public static ExerciseQuestion create(int position, String prompt, Options options, String correctChoice,
                                          String explanation, Integer startMs, Integer endMs) {
        String normalizedPrompt = text(prompt, "prompt", 500, true, true);
        String normalizedExplanation = text(explanation, "explanation", 1000, true, false);
        var choices = new Options(text(options.a(), "options.A", 200, false, true),
                text(options.b(), "options.B", 200, false, true),
                text(options.c(), "options.C", 200, false, true),
                text(options.d(), "options.D", 200, false, options.d() != null)).asMap();
        List<String> values = List.copyOf(choices.values());
        for (int first = 0; first < values.size(); first++) {
            for (int second = first + 1; second < values.size(); second++) {
                if (values.get(first).equalsIgnoreCase(values.get(second))) {
                    throw LessonService.invalid("options");
                }
            }
        }
        if (correctChoice == null || !choices.containsKey(correctChoice)) {
            throw LessonService.invalid("correctChoice");
        }
        if (startMs == null && endMs != null || startMs != null && endMs == null) {
            throw LessonService.invalid(startMs == null ? "startMs" : "endMs");
        }
        if (startMs != null && startMs < 0) {
            throw LessonService.invalid("startMs");
        }
        if (endMs != null && (endMs <= startMs || endMs > 43_200_000)) {
            throw LessonService.invalid("endMs");
        }
        return new ExerciseQuestion(UUID.randomUUID(), position, normalizedPrompt, choices, correctChoice,
                normalizedExplanation, startMs, endMs);
    }

    public record Options(String a, String b, String c, String d) {
        public Map<String, String> asMap() {
            return d == null ? Map.of("A", a, "B", b, "C", c) : Map.of("A", a, "B", b, "C", c, "D", d);
        }
    }

    private static String text(String input, String field, int max, boolean allowNewline, boolean required) {
        if (input == null && !required) {
            return null;
        }
        if (input == null || input.codePoints().anyMatch(cp ->
                (Character.isISOControl(cp) && !(allowNewline && cp == '\n'))
                        || (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE))) {
            throw LessonService.invalid(field);
        }
        String value = input.trim();
        if ((required && value.isEmpty()) || value.codePointCount(0, value.length()) > max) {
            throw LessonService.invalid(field);
        }
        return value.isEmpty() ? null : value;
    }
}
