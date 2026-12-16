package com.toeic.vocabulary.core;

public class SavedCardQuotaException extends RuntimeException {
    private final int limit;
    private final int current;

    public SavedCardQuotaException(int limit, int current) {
        super("Saved card limit reached");
        this.limit = limit;
        this.current = current;
    }

    public int limit() { return limit; }
    public int current() { return current; }
}
