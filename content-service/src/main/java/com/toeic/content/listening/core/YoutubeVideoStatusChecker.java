package com.toeic.content.listening.core;

public interface YoutubeVideoStatusChecker {
    enum Reason { MADE_FOR_KIDS, NOT_EMBEDDABLE, UNAVAILABLE, STATUS_UNKNOWN }

    record Result(boolean embed, Reason reason) {
        public static Result denied(Reason reason) {
            return new Result(false, reason);
        }
    }

    Result check(String videoId);
}
