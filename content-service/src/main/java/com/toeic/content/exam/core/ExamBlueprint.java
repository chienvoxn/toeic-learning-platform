package com.toeic.content.exam.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

public final class ExamBlueprint {
    private static final List<Integer> COUNTS = List.of(6, 25, 39, 30, 30, 16, 54);
    private static final List<Integer> MINUTES = List.of(5, 10, 15, 15, 15, 10, 50);
    private static final Set<String> TEXT_KINDS = Set.of("text", "email", "notice", "article",
            "advertisement", "chat", "form", "table", "schedule", "invoice", "memo", "chart-as-text");

    private ExamBlueprint() {}

    public record Part(int part, int questionCount, int suggestedMinutes) {}
    public record Asset(String ref, String source, String license, String sha256) {}

    public static List<Part> parts() {
        return java.util.stream.IntStream.range(0, COUNTS.size())
                .mapToObj(i -> new Part(i + 1, COUNTS.get(i), MINUTES.get(i))).toList();
    }

    public static Map<String, Asset> validate(JsonNode manifest) {
        fields(manifest, "manifestVersion slug title tier revision theme source license sections");
        integer(manifest.get("manifestVersion"), 1, 1, "manifestVersion");
        integer(manifest.get("revision"), 1, Integer.MAX_VALUE, "revision");
        require(string(manifest, "slug").matches("[a-z0-9]+(-[a-z0-9]+)*")
                && manifest.get("slug").asString().length() <= 100, "slug");
        require(Set.of("FREE", "PRO").contains(string(manifest, "tier")), "tier");
        for (String key : List.of("title", "theme", "source", "license")) string(manifest, key);

        var sections = array(manifest, "sections", 7, 7);
        var assets = new HashMap<String, Asset>();
        int position = 1;
        for (Part part : parts()) {
            JsonNode section = sections.get(part.part() - 1);
            fields(section, "part groups");
            integer(section.get("part"), part.part(), part.part(), "Parts must be in order");
            var groups = array(section, "groups", 1, 30);
            var shapes = new HashMap<String, Integer>();
            var groupKeys = new HashSet<String>();
            int start = position;
            for (JsonNode group : groups) {
                fields(group, "groupKey kind documents questions");
                require(groupKeys.add(key(group, "groupKey")), "duplicate groupKey");
                String kind = string(group, "kind");
                var documents = array(group, "documents", 0, 3);
                var questions = array(group, "questions", 1, 5);
                var docKeys = new HashSet<String>();
                var kinds = new HashMap<String, Integer>();
                for (JsonNode document : documents) {
                    require(docKeys.add(key(document, "docKey")), "duplicate docKey");
                    kinds.merge(validateDocument(document, assets), 1, Integer::sum);
                }
                validateGroup(part.part(), kind, questions.size(), documents.size(), kinds);
                if (part.part() == 6) {
                    String passage = string(documents.getFirst(), "body");
                    int lastMarker = -1;
                    for (int i = 0; i < questions.size(); i++) {
                        int marker = passage.indexOf("[" + (position + i) + "]");
                        require(marker > lastMarker, "missing or unordered Part 6 blank");
                        lastMarker = marker;
                    }
                }
                shapes.merge(kind + questions.size(), 1, Integer::sum);
                for (JsonNode question : questions) validateQuestion(question, part.part(), position++);
            }
            require(position - start == part.questionCount(), "wrong question count for Part " + part.part());
            if (part.part() == 7) {
                require(shapes.equals(Map.of("single3", 9, "single2", 1, "double5", 2, "triple5", 3)),
                        "wrong Part 7 group distribution");
            }
        }
        return Map.copyOf(assets);
    }

    private static void validateGroup(int part, String kind, int questions, int docs, Map<String, Integer> kinds) {
        int audio = kinds.getOrDefault("audio", 0);
        int images = kinds.getOrDefault("image", 0);
        boolean valid = switch (part) {
            case 1 -> kind.equals("photo") && questions == 1 && docs == 2 && audio == 1 && images == 1;
            case 2 -> kind.equals("item") && questions == 1 && docs == 1 && audio == 1;
            case 3, 4 -> kind.equals(part == 3 ? "conversation" : "talk")
                    && questions == 3 && audio == 1 && docs <= 2
                    && kinds.keySet().stream().allMatch(Set.of("audio", "image", "table", "schedule", "chart-as-text")::contains);
            case 5 -> kind.equals("item") && questions == 1 && docs == 0;
            case 6 -> kind.equals("single") && questions == 4 && docs == 1 && audio + images == 0;
            case 7 -> audio == 0 && switch (kind) {
                case "single" -> docs == 1 && questions >= 2 && questions <= 3;
                case "double" -> docs == 2 && questions == 5;
                case "triple" -> docs == 3 && questions == 5;
                default -> false;
            };
            default -> false;
        };
        require(valid, "invalid group in Part " + part);
    }

    private static String validateDocument(JsonNode doc, Map<String, Asset> assets) {
        fields(doc, "docKey kind body transcript voices assetRef imagePrompt altText source license sha256");
        String kind = string(doc, "kind");
        if (kind.equals("audio") || kind.equals("image")) {
            if (kind.equals("audio")) {
                string(doc, "transcript");
                for (JsonNode voice : array(doc, "voices", 1, 3)) {
                    require(voice.isTextual() && Set.of("M", "W").contains(voice.asString()), "voices");
                }
            } else {
                string(doc, "imagePrompt");
                string(doc, "altText");
            }
            require(doc.get("body") == null || doc.get("body").isNull(), "media body must be null");
            String ref = string(doc, "assetRef");
            require(ref.matches(kind.equals("audio") ? "[a-zA-Z0-9_-]{1,100}\\.mp3"
                    : "[a-zA-Z0-9_-]{1,100}\\.(png|jpe?g)"), "assetRef");
            String hash = string(doc, "sha256");
            require(hash.matches("[a-f0-9]{64}"), "sha256");
            var asset = new Asset(ref, string(doc, "source"), string(doc, "license"), hash);
            Asset prior = assets.putIfAbsent(ref, asset);
            require(prior == null || prior.equals(asset), "conflicting provenance for assetRef");
        } else {
            require(TEXT_KINDS.contains(kind) && !doc.has("assetRef"), "document kind or assetRef");
            string(doc, "body");
        }
        for (String optional : List.of("altText", "imagePrompt", "source", "license")) {
            if (doc.has(optional)) string(doc, optional);
        }
        if (doc.has("transcript") && !doc.get("transcript").isNull()) string(doc, "transcript");
        return kind;
    }

    private static void validateQuestion(JsonNode q, int part, int position) {
        fields(q, "examPosition prompt choices correct explanation");
        integer(q.get("examPosition"), position, position, "examPosition must be continuous");
        string(q, "prompt");
        string(q, "explanation");
        String options = part == 2 ? "A B C" : "A B C D";
        JsonNode choices = q.get("choices");
        fields(choices, options);
        var texts = new HashSet<String>();
        for (String option : options.split(" ")) {
            String choice = string(choices, option);
            require(texts.add(choice.strip()), "duplicate choice");
            if (part == 1) require(choice.equals("Statement (" + option + ")"), "Part 1 choice label");
        }
        require(choices.has(string(q, "correct")), "correct choice unavailable");
    }

    private static List<JsonNode> array(JsonNode node, String key, int min, int max) {
        JsonNode value = node.get(key);
        require(value != null && value.isArray() && value.size() >= min && value.size() <= max, key);
        return List.copyOf(value.values());
    }

    private static String key(JsonNode node, String field) {
        String value = string(node, field);
        require(value.matches("[a-zA-Z0-9_-]{1,100}"), field);
        return value;
    }

    private static String string(JsonNode node, String key) {
        JsonNode value = node.get(key);
        require(value != null && value.isTextual() && !value.asString().isBlank()
                && value.asString().length() <= 16000 && value.asString().indexOf(0) < 0, key);
        return value.asString();
    }

    private static void fields(JsonNode node, String allowed) {
        require(node != null && node.isObject(), "expected object");
        Set<String> names = Set.of(allowed.split(" "));
        require(names.containsAll(node.propertyNames()), "unknown field");
    }

    private static void integer(JsonNode node, int min, int max, String message) {
        require(node != null && node.isIntegralNumber() && node.canConvertToInt()
                && node.asInt() >= min && node.asInt() <= max, message);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }
}
