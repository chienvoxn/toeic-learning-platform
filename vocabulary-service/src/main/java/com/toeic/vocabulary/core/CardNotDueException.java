package com.toeic.vocabulary.core;

public class CardNotDueException extends RuntimeException {
    public CardNotDueException(String message) {
        super(message);
    }
}
