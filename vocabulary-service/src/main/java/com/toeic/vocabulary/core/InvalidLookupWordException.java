package com.toeic.vocabulary.core;

public class InvalidLookupWordException extends RuntimeException {
    public InvalidLookupWordException() {
        super("Expected one English word of at most 120 characters");
    }
}
