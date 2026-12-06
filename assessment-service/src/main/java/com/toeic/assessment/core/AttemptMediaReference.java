package com.toeic.assessment.core;

import java.util.UUID;
import java.util.regex.Pattern;

final class AttemptMediaReference {
    private static final String PREFIX = "/ms/v1/contents/media/";
    private static final Pattern FILE_NAME = Pattern.compile("[\\p{L}\\p{N}_ .-]{1,512}");

    private AttemptMediaReference() {}

    static String fileName(String reference) {
        if (reference == null || !reference.startsWith(PREFIX)) return null;
        String name = reference.substring(PREFIX.length());
        if (!FILE_NAME.matcher(name).matches() || !name.equals(name.strip())
                || name.startsWith(".") || name.contains("..")) return null;
        return name;
    }

    static String url(UUID attemptId, UUID questionId, String role, String reference) {
        return fileName(reference) == null ? null
                : "/ms/v1/attempts/" + attemptId + "/questions/" + questionId + "/media/" + role;
    }
}
