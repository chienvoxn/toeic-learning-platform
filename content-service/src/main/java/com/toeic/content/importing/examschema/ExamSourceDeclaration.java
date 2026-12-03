package com.toeic.content.importing.examschema;

public record ExamSourceDeclaration(
        String sourceId,
        String revision,
        String retrievedAt,
        String url
) {
}
