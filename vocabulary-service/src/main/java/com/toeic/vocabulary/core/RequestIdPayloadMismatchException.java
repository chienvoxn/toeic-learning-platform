package com.toeic.vocabulary.core;

public class RequestIdPayloadMismatchException extends RuntimeException {
    public RequestIdPayloadMismatchException(String message) {
        super(message);
    }
}
