package com.toeic.interaction.listening.core;

import java.util.Map;

public final class ListeningException extends RuntimeException {
    private final int status;
    private final String code;
    private final Map<String, ?> details;
    private final Long retryAfter;

    public ListeningException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public ListeningException(int status, String code, String message, Map<String, ?> details) {
        this(status, code, message, details, null);
    }

    private ListeningException(int status, String code, String message, Map<String, ?> details, Long retryAfter) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details;
        this.retryAfter = retryAfter;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Map<String, ?> details() {
        return details;
    }

    public Long retryAfter() {
        return retryAfter;
    }

    public static ListeningException rateLimited(long retryAfter) {
        return new ListeningException(429, "RATE_LIMITED", "Too many exercise attempts", null, retryAfter);
    }

    public static ListeningException validationFailed(String field, String message) {
        return new ListeningException(400, "VALIDATION_FAILED", message, Map.of("field", field));
    }

    public static ListeningException unauthorized(String message) {
        return new ListeningException(401, "UNAUTHORIZED", message);
    }

    public static ListeningException forbidden(String message) {
        return new ListeningException(403, "FORBIDDEN", message);
    }

    public static ListeningException notFound(String message) {
        return new ListeningException(404, "NOT_FOUND", message);
    }

    public static ListeningException staleVersion(long currentVersion) {
        return new ListeningException(409, "STALE_VERSION", "Note version conflict",
                Map.of("currentVersion", currentVersion));
    }

    public static ListeningException limitReached(String limit, int max) {
        return new ListeningException(409, "LIMIT_REACHED", "Note limit reached",
                Map.of("limit", limit, "max", max));
    }

    public static ListeningException dependencyUnavailable() {
        return new ListeningException(503, "DEPENDENCY_UNAVAILABLE", "Content service is unavailable");
    }
}
