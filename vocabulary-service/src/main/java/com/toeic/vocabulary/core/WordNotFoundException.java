package com.toeic.vocabulary.core;

public class WordNotFoundException extends RuntimeException {
    public WordNotFoundException() {
        super("Word not found");
    }
}
