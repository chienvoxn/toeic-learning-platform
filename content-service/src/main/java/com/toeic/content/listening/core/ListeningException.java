package com.toeic.content.listening.core;

import java.util.Map;

public final class ListeningException extends RuntimeException {
    private final int status;
    private final String code;
    private final Map<String, ?> details;

    public ListeningException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public ListeningException(int status, String code, String message, Map<String, ?> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    public int status() { return status; }
    public String code() { return code; }
    public Map<String, ?> details() { return details; }

    public static ListeningException storageUnavailable() {
        return new ListeningException(503, "STORAGE_UNAVAILABLE", "Media storage is unavailable");
    }

    public static ListeningException notFound() {
        return new ListeningException(404, "NOT_FOUND", "Media not found");
    }

    public static ListeningException expired() {
        return new ListeningException(410, "RESERVATION_EXPIRED", "Upload reservation has expired");
    }
}
