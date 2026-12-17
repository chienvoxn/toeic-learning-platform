package com.toeic.assessment.core;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ExamSnapshot(UUID testId, String title, UUID revisionId, int revision, String requiredPlan,
                           List<Section> sections) {
    public record Section(int part, List<Group> groups) {}
    public record Group(UUID id, int position, String kind, List<Document> documents, List<Question> questions) {}
    public record Document(UUID id, int position, String kind, String body, String altText, Media media) {}
    public record Media(UUID mediaId, String contentType) {}
    public record Question(UUID id, int examPosition, String prompt, Map<String, String> choices,
                           String correct, String explanation) {}
}
