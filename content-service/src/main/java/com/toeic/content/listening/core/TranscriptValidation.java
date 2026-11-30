package com.toeic.content.listening.core;

import java.util.List;
import java.util.Map;

public final class TranscriptValidation {
    private TranscriptValidation() {}

    public static void validate(List<Lesson.Segment> segments) {
        if (segments == null || segments.size() > 2_000) {
            throw invalid();
        }
        int previousEnd = 0;
        for (Lesson.Segment segment : segments) {
            if (segment == null || segment.startMs() == null || segment.endMs() == null
                    || segment.startMs() < previousEnd || segment.endMs() <= segment.startMs()
                    || segment.text() == null || segment.text().indexOf(0) >= 0
                    || segment.text().codePointCount(0, segment.text().length()) > 500) {
                throw invalid();
            }
            previousEnd = segment.endMs();
        }
    }

    private static ListeningException invalid() {
        return new ListeningException(400, "VALIDATION_FAILED", "Invalid transcript", Map.of("field", "segments"));
    }
}
