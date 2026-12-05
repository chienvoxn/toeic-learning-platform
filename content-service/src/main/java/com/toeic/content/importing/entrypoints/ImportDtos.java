package com.toeic.content.importing.entrypoints;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.toeic.content.importing.service.ImportJobView;
import com.toeic.content.importing.service.OwnerPreviewView;
import com.toeic.content.importing.service.ValidationReportView;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ImportDtos {
    public record CommitResultDto(UUID importId, String state, List<ResultRefDto> resultRefs) {}

    static List<ResultRefDto> resultRefs(
            List<com.toeic.content.importing.service.ImportServiceResult.ResultRef> refs) {
        return refs == null ? null : refs.stream().map(ref -> new ResultRefDto(ref.position(), ref.kind(),
                ref.id(), ref.title(), ref.status(), ref.outputState())).toList();
    }
    private ImportDtos() {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorResponse(
            String code,
            String message,
            boolean retryable,
            Map<String, Object> details
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SummaryDto(
            Map<String, Integer> countsByPart,
            int warnings,
            int errors
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ImportJobDto(
            UUID importId,
            String kind,
            String state,
            String createdAt,
            String expiresAt,
            Boolean duplicate,
            String packageSha256Prefix,
            SummaryDto summary
    ) {
        public static ImportJobDto from(ImportJobView view) {
            return new ImportJobDto(
                    view.importId(),
                    view.kind().name(),
                    view.state().name(),
                    formatUtc(view.createdAt()),
                    formatUtc(view.expiresAt()),
                    view.duplicate() ? Boolean.TRUE : null,
                    view.packageSha256Prefix(),
                    view.summary() == null
                            ? null
                            : new SummaryDto(
                                    view.summary().countsByPart(),
                                    view.summary().warnings(),
                                    view.summary().errors())
            );
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ImportJobDetailDto(
            UUID importId,
            String kind,
            String state,
            String createdAt,
            String expiresAt,
            Boolean duplicate,
            String packageSha256Prefix,
            SummaryDto summary,
            ValidationReportDto report,
            List<ResultRefDto> resultRefs
    ) {
        public static ImportJobDetailDto from(ImportJobView view, ValidationReportView reportView) {
            return from(view, reportView, null);
        }

        public static ImportJobDetailDto from(ImportJobView view, ValidationReportView reportView,
                                             List<ResultRefDto> results) {
            ImportJobDto base = ImportJobDto.from(view);
            return new ImportJobDetailDto(
                    base.importId(),
                    base.kind(),
                    base.state(),
                    base.createdAt(),
                    base.expiresAt(),
                    base.duplicate(),
                    base.packageSha256Prefix(),
                    base.summary(),
                    reportView == null ? null : ValidationReportDto.from(reportView),
                    results
            );
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ValidationReportDto(
            Integer schemaVersion,
            SourceInfoDto source,
            CountsDto counts,
            List<ReportItemDto> items,
            List<QuarantinedItemDto> quarantined,
            boolean truncated
    ) {
        public static ValidationReportDto from(ValidationReportView view) {
            return new ValidationReportDto(
                    view.schemaVersion(),
                    view.source() == null
                            ? null
                            : new SourceInfoDto(
                                    view.source().sourceId(),
                                    view.source().name(),
                                    view.source().revision(),
                                    view.source().approved()),
                    view.counts() == null
                            ? null
                            : new CountsDto(
                                    view.counts().quizzes(),
                                    view.counts().questions(),
                                    view.counts().groups(),
                                    view.counts().warnings(),
                                    view.counts().errors(),
                                    view.counts().missingExplanation(),
                                    view.counts().byPart()),
                    view.items().stream()
                            .map(i -> new ReportItemDto(i.sourceItemId(), i.severity(), i.code(), i.field()))
                            .toList(),
                    view.quarantined().stream()
                            .map(q -> new QuarantinedItemDto(q.sourceItemId(), q.reason()))
                            .toList(),
                    view.truncated()
            );
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SourceInfoDto(
            String sourceId,
            String name,
            String revision,
            boolean approved
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CountsDto(
            int quizzes,
            int questions,
            int groups,
            int warnings,
            int errors,
            int missingExplanation,
            Map<String, Integer> byPart
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReportItemDto(
            String sourceItemId,
            String severity,
            String code,
            String field
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record QuarantinedItemDto(
            String sourceItemId,
            String reason
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ResultRefDto(
            int position,
            String kind,
            UUID id,
            String title,
            String status,
            String outputState
    ) {}

    public record OwnerPreviewDto(
            UUID importId,
            String quizKey,
            int page,
            int pageSize,
            int totalPages,
            int totalQuestions,
            List<QuizInfoDto> quizzes,
            List<PreviewQuestionDto> questions
    ) {
        public static OwnerPreviewDto from(OwnerPreviewView view) {
            return new OwnerPreviewDto(
                    view.importId(),
                    view.quizKey(),
                    view.page(),
                    view.pageSize(),
                    view.totalPages(),
                    view.totalQuestions(),
                    view.quizzes().stream()
                            .map(q -> new QuizInfoDto(q.quizKey(), q.title(), q.part(), q.premium(), q.questionCount()))
                            .toList(),
                    view.questions().stream()
                            .map(q -> new PreviewQuestionDto(
                                    q.sourceItemId(),
                                    q.position(),
                                    q.groupKey(),
                                    q.prompt(),
                                    q.options().stream().map(o -> new OptionItemDto(o.key(), o.text())).toList(),
                                    q.correct(),
                                    q.explanation() == null
                                            ? new ExplanationDto(null, null)
                                            : new ExplanationDto(q.explanation().vi(), q.explanation().en()),
                                    q.passage() == null
                                            ? null
                                            : new PassageDto(q.passage().ref(), q.passage().text())))
                            .toList()
            );
        }
    }

    public record QuizInfoDto(
            String quizKey,
            String title,
            int part,
            boolean premium,
            int questionCount
    ) {}

    public record PreviewQuestionDto(
            String sourceItemId,
            int position,
            String groupKey,
            String prompt,
            List<OptionItemDto> options,
            String correct,
            ExplanationDto explanation,
            PassageDto passage
    ) {}

    public record OptionItemDto(String key, String text) {}

    public record ExplanationDto(String vi, String en) {}

    public record PassageDto(String ref, String text) {}

    private static String formatUtc(OffsetDateTime odt) {
        return odt == null ? null : DateTimeFormatter.ISO_INSTANT.format(odt.toInstant());
    }
}
