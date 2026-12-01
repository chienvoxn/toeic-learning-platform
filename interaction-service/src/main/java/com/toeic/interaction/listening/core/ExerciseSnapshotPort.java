package com.toeic.interaction.listening.core;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ExerciseSnapshotPort {
    Snapshot requireSnapshot(UUID lessonId);

    record Snapshot(long lessonVersion, String title, String topic, String level, List<Question> questions) {}

    record Question(UUID questionId, int position, String prompt, Map<String, String> options,
                    String correctChoice, String explanation, Integer startMs, Integer endMs) {
        @Override
        public String toString() {
            return "Question[questionId=" + questionId + ", position=" + position + "]";
        }
    }
}
