package com.toeic.content.importing.service;

import com.toeic.content.core.Quiz;
import com.toeic.content.core.QuizQuestion;
import com.toeic.content.data.persistence.ContentProvenance;
import com.toeic.content.data.persistence.ContentProvenanceRepository;
import com.toeic.content.data.persistence.ContentSourceRepository;
import com.toeic.content.data.persistence.QuizWriter;
import com.toeic.content.importing.core.ImportResultKind;
import com.toeic.content.importing.core.ImportResultState;
import com.toeic.content.importing.data.ImportJobRecord;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.service.ImportServiceResult.ResultRef;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public class ExamCommitWriter {
    record Draft(OwnerPreviewView.QuizInfo quiz, List<OwnerPreviewView.PreviewQuestion> questions) {}
    static final class SourceChanged extends RuntimeException {}
    static final class LeaseLostException extends RuntimeException {}

    private final JdbcImportJobRepository jobs;
    private final QuizWriter quizzes;
    private final ContentProvenanceRepository provenance;
    private final ContentSourceRepository sources;
    private final TransactionTemplate transaction;

    public ExamCommitWriter(JdbcImportJobRepository jobs, QuizWriter quizzes,
                            ContentProvenanceRepository provenance, ContentSourceRepository sources,
                            PlatformTransactionManager manager) {
        this.jobs = jobs;
        this.quizzes = quizzes;
        this.provenance = provenance;
        this.sources = sources;
        this.transaction = new TransactionTemplate(manager);
    }

    List<ResultRef> write(ImportJobRecord job, long fence, List<Draft> drafts,
                          SourceApprovalEntry source, String transforms, Consumer<String> fault) {
        return write(job, fence, drafts, source, transforms, fault, () -> false);
    }

    List<ResultRef> write(ImportJobRecord job, long fence, List<Draft> drafts,
                          SourceApprovalEntry source, String transforms, Consumer<String> fault,
                          BooleanSupplier leaseLost) {
        return transaction.execute(status -> {
            if (leaseLost.getAsBoolean()) {
                throw new LeaseLostException();
            }
            var approved = sources.lockBySourceId(source.compositeSourceId())
                    .filter(row -> source.revision().equals(row.revision())
                            && source.kind().name().equals(row.kind())
                            && source.licenseSpdx().equals(row.licenseSpdx())
                            && source.approvalRef().equals(row.approvalRef())
                            && (source.licenseTextSha256() == null
                                || Objects.equals(source.licenseTextSha256(), row.licenseTextSha256())))
                    .orElseThrow(SourceChanged::new);
            List<ResultRef> refs = new ArrayList<>();
            for (Draft draft : drafts) {
                Quiz quiz = new Quiz(job.ownerUserId(), draft.quiz().title(), draft.quiz().part(),
                        draft.quiz().premium(), false);
                Map<String, UUID> groups = new HashMap<>();
                List<QuizQuestion> rows = draft.questions().stream()
                        .map(question -> toQuestion(quiz.quizId, groups, question)).toList();
                quizzes.insert(quiz, rows);
                quizzes.flush();
                fault.accept("after_commit_quiz");
                provenance.upsert(new ContentProvenance("QUIZ", quiz.quizId, approved.sourceId(),
                        draft.quiz().quizKey(), job.packageSha256(), approved.licenseSpdx(), approved.attribution(),
                        false, transforms, null, null, null));
                int position = refs.size();
                jobs.addResult(job.importId(), position, ImportResultKind.QUIZ, quiz.quizId,
                        ImportResultState.ACTIVE, quiz.title, "DRAFT");
                refs.add(new ResultRef(position, "QUIZ", quiz.quizId, quiz.title, "DRAFT", "ACTIVE"));
            }
            fault.accept("before_complete_commit");
            if (leaseLost.getAsBoolean()) {
                throw new LeaseLostException();
            }
            if (!jobs.completeCommit(job.importId(), fence)) {
                throw new IllegalStateException("Commit fence or lease lost");
            }
            return List.copyOf(refs);
        });
    }

    private static QuizQuestion toQuestion(UUID quizId, Map<String, UUID> groups,
                                           OwnerPreviewView.PreviewQuestion question) {
        Map<String, String> options = new HashMap<>();
        question.options().forEach(option -> options.put(option.key(), option.text()));
        String explanation = question.explanation().vi();
        if (explanation == null || explanation.isBlank()) {
            explanation = question.explanation().en();
        }
        UUID groupId = question.groupKey() == null ? null
                : groups.computeIfAbsent(question.groupKey(), key -> UUID.randomUUID());
        return new QuizQuestion(quizId, question.position(), question.prompt(), options.get("A"),
                options.get("B"), options.get("C"), options.get("D"), question.correct(),
                explanation == null ? "" : explanation, question.passage() == null ? null : question.passage().text(),
                null, null, groupId);
    }
}
