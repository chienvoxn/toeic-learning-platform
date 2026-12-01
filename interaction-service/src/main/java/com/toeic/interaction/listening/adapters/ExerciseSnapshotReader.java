package com.toeic.interaction.listening.adapters;

import com.toeic.interaction.listening.core.ExerciseSnapshotPort.Question;
import com.toeic.interaction.listening.core.ExerciseSnapshotPort.Snapshot;
import com.toeic.interaction.listening.core.ListeningException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

final class ExerciseSnapshotReader {
    private ExerciseSnapshotReader() {}

    static Snapshot read(JsonNode payload) {
        require(payload != null && payload.isObject() && payload.path("accessible").isBoolean());
        if (!payload.path("accessible").asBoolean()) {
            require(payload.size() == 1);
            throw ListeningException.notFound("Lesson not found");
        }

        JsonNode version = payload.path("lessonVersion");
        require(version.isIntegralNumber() && version.canConvertToLong() && version.asLong() >= 0);
        String title = lessonTitle(payload.path("title"));
        String topic = text(payload, "topic", 24, false, false);
        String level = text(payload, "level", 16, false, false);
        JsonNode questions = payload.path("questions");
        require(questions.isArray() && questions.size() >= 1 && questions.size() <= 30);
        List<Question> parsed = new ArrayList<>(questions.size());
        var questionIds = new HashSet<UUID>();
        for (JsonNode node : questions) {
            Question question = question(node);
            require(questionIds.add(question.questionId()));
            parsed.add(question);
        }
        parsed.sort(Comparator.comparingInt(Question::position));
        for (int i = 0; i < parsed.size(); i++) {
            require(parsed.get(i).position() == i + 1);
        }
        return new Snapshot(version.asLong(), title, topic, level, List.copyOf(parsed));
    }

    private static String lessonTitle(JsonNode node) {
        require(node.isTextual());
        String title = node.asText();
        require(!title.isBlank() && title.indexOf(0) < 0 && title.codePointCount(0, title.length()) <= 160
                && title.codePoints().noneMatch(cp -> cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE));
        return title;
    }

    private static Question question(JsonNode node) {
        require(node.isObject());
        String rawId = text(node, "questionId", 36, true, false);
        UUID id = UUID.fromString(rawId);
        require(id.toString().equalsIgnoreCase(rawId));
        Integer position = integer(node, "position");
        require(position != null);
        String prompt = text(node, "prompt", 500, true, true);
        JsonNode choices = node.path("options");
        require(choices.isObject() && (choices.size() == 3 || choices.size() == 4));
        var options = new LinkedHashMap<String, String>();
        for (String choice : List.of("A", "B", "C", "D")) {
            String option = text(choices, choice, 200, !"D".equals(choice) || choices.has("D"), false);
            if (option != null) {
                require(options.values().stream().noneMatch(option::equalsIgnoreCase));
                options.put(choice, option);
            }
        }
        require(options.size() == choices.size());
        String correct = text(node, "correctChoice", 1, true, false);
        require(options.containsKey(correct));
        String explanation = text(node, "explanation", 1000, false, true);
        Integer start = integer(node, "startMs");
        Integer end = integer(node, "endMs");
        require((start == null && end == null)
                || (start != null && end != null && start >= 0 && end > start && end <= 43_200_000));
        return new Question(id, position, prompt, Map.copyOf(options), correct, explanation, start, end);
    }

    private static String text(JsonNode object, String field, int max, boolean required, boolean allowNewline) {
        JsonNode node = object.path(field);
        if (!required && (node.isNull() || node.isMissingNode())) {
            return null;
        }
        require(node.isTextual());
        String value = node.asText();
        require(!value.trim().isEmpty() && value.codePointCount(0, value.length()) <= max);
        require(value.codePoints().noneMatch(cp -> (Character.isISOControl(cp) && !(allowNewline && cp == '\n'))
                || (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE)));
        return value;
    }

    private static Integer integer(JsonNode object, String field) {
        JsonNode node = object.path(field);
        if (node.isNull() || node.isMissingNode()) {
            return null;
        }
        require(node.isIntegralNumber() && node.canConvertToInt());
        return node.asInt();
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw ListeningException.dependencyUnavailable();
        }
    }
}
