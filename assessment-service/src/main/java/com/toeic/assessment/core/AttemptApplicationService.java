package com.toeic.assessment.core;

import com.toeic.assessment.adapters.http.QuizClient;
import com.toeic.assessment.adapters.security.IdentityClient;
import com.toeic.assessment.data.jdbc.DailyAttemptQuota;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AttemptApplicationService {
    private static final int MAX_PROGRESS_SECONDS = 24 * 60 * 60;
    private static final int PROGRESS_CLOCK_TOLERANCE_SECONDS = 2;
    private static final long MAX_CLIENT_REVISION = 9_007_199_254_740_991L;

    private final AttemptStore attempts;
    private final AttemptQuestionStore questions;
    private final OutboxStore outbox;
    private final IdentityClient identity;
    private final QuizClient quizzes;
    private final DailyAttemptQuota dailyQuota;

    @Value("${assessment.progress.expiry-days:7}")
    private long progressExpiryDays = 7;

    AttemptApplicationService(
            AttemptStore attempts,
            AttemptQuestionStore questions,
            OutboxStore outbox,
            IdentityClient identity,
            QuizClient quizzes,
            DailyAttemptQuota dailyQuota
    ) {
        this.attempts = attempts;
        this.questions = questions;
        this.outbox = outbox;
        this.identity = identity;
        this.quizzes = quizzes;
        this.dailyQuota = dailyQuota;
    }

    private List<AttemptView.Question> projection(UUID attemptId, boolean graded) {
        return questions.findByAttemptId(attemptId).stream()
                .map(q -> {
                    Map<String, String> choices = new java.util.LinkedHashMap<>();
                    if (q.optionA != null) choices.put("A", q.optionA);
                    if (q.optionB != null) choices.put("B", q.optionB);
                    if (q.optionC != null) choices.put("C", q.optionC);
                    if (q.optionD != null && !q.optionD.isBlank()) choices.put("D", q.optionD);
                    return new AttemptView.Question(
                            q.questionId,
                            q.position,
                            q.prompt,
                            choices,
                            q.selectedChoice,
                            graded ? q.correctChoice.equals(q.selectedChoice) : null,
                            graded ? q.correctChoice : null,
                            graded ? q.explanation : null,
                            q.passageText,
                            AttemptMediaReference.url(attemptId, q.questionId, "audio", q.audioUrl),
                            AttemptMediaReference.url(attemptId, q.questionId, "image", q.imageUrl),
                            q.groupId
                    );
                })
                .toList();
    }

    private AttemptView view(Attempt attempt) {
        var attemptQuestions = projection(
                attempt.attemptId,
                attempt.isGraded()
        );
        return new AttemptView(
                attempt.attemptId,
                attempt.quizId,
                attempt.status.name(),
                attemptQuestions.size(),
                attempt.correctCount,
                attempt.createdAt,
                attemptQuestions,
                attempt.progress(),
                attempt.canResume(OffsetDateTime.now(ZoneOffset.UTC), progressExpiryDays)
        );
    }

    private Attempt own(UUID userId, UUID attemptId) {
        return attempts.findById(attemptId)
                .filter(attempt -> attempt.userId.equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public String mediaFile(String bearer, UUID attemptId, UUID questionId, String role) {
        Attempt attempt = own(identity.requireUser(bearer), attemptId);
        if (attempt.status != AttemptStatus.IN_PROGRESS && attempt.status != AttemptStatus.GRADED) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        var key = new AttemptQuestionKey();
        key.attemptId = attemptId;
        key.questionId = questionId;
        var question = questions.findById(key)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String reference = switch (role) {
            case "audio" -> question.audioUrl;
            case "image" -> question.imageUrl;
            default -> null;
        };
        String fileName = AttemptMediaReference.fileName(reference);
        if (fileName == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return fileName;
    }

    @Transactional
    public AttemptView start(String bearer, UUID quizId) {
        var actor = identity.actor(bearer);
        if (!actor.can("assessment:submit")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        UUID userId = actor.userId();
        var snapshot = quizzes.snapshot(quizId);
        var entitlement = quizzes.entitlement(userId);

        if (snapshot.premium() && !"PRO".equals(entitlement.plan())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Premium membership required"
            );
        }

        // This and the attempt writes must execute in one transaction.
        dailyQuota.reserve(userId, entitlement.dailyLimit());

        var attempt = attempts.save(new Attempt(quizId, userId));
        // Both Content versions define order by the snapshot array.
        int position = 1;
        for (var question : snapshot.questions()) {
            questions.save(new AttemptQuestion(
                    attempt.attemptId,
                    question.id(),
                    position++,
                    question.prompt(),
                    question.options().get("A"),
                    question.options().get("B"),
                    question.options().get("C"),
                    question.options().get("D"),
                    question.correctChoice(),
                    question.explanation(),
                    question.passageText(),
                    question.audioUrl(),
                    question.imageUrl(),
                    question.groupId()
            ));
        }

        return view(attempt);
    }

    @Transactional(readOnly = true)
    public List<AttemptView> mine(String bearer) {
        return attempts.findByUserIdOrderByCreatedAtDesc(identity.requireUser(bearer))
                .stream()
                .map(this::view)
                .toList();
    }

    @Transactional(readOnly = true)
    public AttemptView get(String bearer, UUID attemptId) {
        return view(own(identity.requireUser(bearer), attemptId));
    }

    @Transactional
    public AttemptView.Progress saveProgress(String bearer, UUID attemptId, int position, int elapsed, long revision) {
        UUID userId = identity.requireUser(bearer);
        Attempt attempt = attempts.lockOwn(attemptId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (!attempt.canResume(now, progressExpiryDays)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Attempt cannot be resumed");
        }

        if (position < 1 || elapsed < 0 || elapsed > MAX_PROGRESS_SECONDS
                || revision <= 0 || revision > MAX_CLIENT_REVISION) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid attempt progress");
        }
        AttemptView.Progress current = attempt.progress();
        if (current != null && revision <= current.clientRevision()) {
            return current;
        }

        int previousElapsed = current == null ? 0 : current.elapsedSeconds();
        long attemptAge = Math.max(0, Duration.between(attempt.createdAt, now).toSeconds());
        long availableSeconds = Math.max(0, Duration.between(attempt.lastProgressAt(), now).toSeconds());
        if (elapsed < previousElapsed || elapsed > attemptAge + PROGRESS_CLOCK_TOLERANCE_SECONDS
                || elapsed - previousElapsed > availableSeconds + PROGRESS_CLOCK_TOLERANCE_SECONDS
                || questions.findByAttemptId(attemptId).stream().noneMatch(q -> q.position != null && q.position == position)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid attempt progress");
        }

        attempt.saveProgress(position, elapsed, revision, now);
        attempts.save(attempt);
        return attempt.progress();
    }

    @Transactional
    public AttemptView answer(String bearer, UUID attemptId, UUID questionId, String choice) {
        UUID userId = identity.requireUser(bearer);
        Attempt attempt = attempts.lockOwn(attemptId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        if (attempt.isGraded()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Already graded");
        }

        var key = new AttemptQuestionKey();
        key.attemptId = attemptId;
        key.questionId = questionId;

        var question = questions.findById(key)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        try {
            attempt.answer(question, choice);
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Already graded", ex);
        }
        questions.save(question);
        return view(attempt);
    }

    @Transactional
    public AttemptView submit(String bearer, UUID attemptId) {
        UUID userId = identity.requireUser(bearer);
        Attempt attempt = attempts.lockOwn(attemptId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        if (attempt.grade(questions.findByAttemptId(attemptId))) {
            attempts.save(attempt);
            outbox.save(new EventOutbox(attempt));
        }

        return view(attempt);
    }
}
