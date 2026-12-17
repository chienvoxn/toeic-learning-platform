package com.toeic.assessment.core;

import com.toeic.assessment.adapters.http.QuizClient;
import com.toeic.assessment.adapters.security.IdentityClient;
import com.toeic.assessment.data.jdbc.DailyAttemptQuota;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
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
                            q.groupId, q.part, q.examPosition
                    );
                })
                .toList();
    }

    private AttemptView view(Attempt attempt) {
        return view(attempt, false);
    }

    private AttemptView view(Attempt attempt, boolean summary) {
        if (attempt.testId != null) {
            int total = attempt.structure.getLast().lastPosition();
            var attemptQuestions = summary ? null : projection(attempt.attemptId, attempt.isGraded());
            List<AttemptView.PartResult> breakdown = !summary && attempt.isGraded()
                    ? attempt.structure.stream().map(section -> partResult(section.part(), attemptQuestions)).toList()
                    : null;
            var parts = attempt.parts();
            return new AttemptView(attempt.attemptId, null, attempt.status.name(), total, attempt.correctCount,
                    attempt.createdAt, attemptQuestions, summary ? null : attempt.progress(),
                    attempt.canResume(OffsetDateTime.now(ZoneOffset.UTC), progressExpiryDays),
                    attempt.testId, attempt.testTitle, attempt.revision, parts.size() == 7 ? "FULL" : "PART",
                    parts, attempt.durationMinutes, total, summary ? null : attempt.structure,
                    summary ? null : attempt.finishReason, breakdown,
                    breakdown == null ? null : score(breakdown, true),
                    breakdown == null ? null : score(breakdown, false));
        }
        var attemptQuestions = projection(attempt.attemptId, attempt.isGraded());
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

    private static AttemptView.PartResult partResult(int part, List<AttemptView.Question> questions) {
        var selected = questions.stream().filter(question -> question.part() == part).toList();
        int correct = (int) selected.stream().filter(question -> Boolean.TRUE.equals(question.correct())).count();
        int answered = (int) selected.stream().filter(question -> question.selectedChoice() != null).count();
        return new AttemptView.PartResult(part, selected.size(), correct, answered);
    }

    private static AttemptView.Score score(List<AttemptView.PartResult> parts, boolean listening) {
        var selected = parts.stream().filter(part -> (part.part() <= 4) == listening).toList();
        return new AttemptView.Score(selected.stream().mapToInt(AttemptView.PartResult::total).sum(),
                selected.stream().mapToInt(AttemptView.PartResult::correct).sum());
    }

    @Transactional(readOnly = true)
    public void requireGroupMedia(String bearer, UUID attemptId, UUID groupId, UUID mediaId) {
        Attempt attempt = own(identity.requireUser(bearer), attemptId);
        if (attempt.structure == null || attempt.structure.stream().flatMap(section -> section.groups().stream())
                .filter(group -> group.id().equals(groupId)).flatMap(group -> group.documents().stream())
                .noneMatch(document -> mediaId.equals(document.mediaId()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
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

    public record StartResult(AttemptView attempt, boolean created) {}

    @Transactional
    public StartResult startExam(String bearer, UUID testId, List<Integer> parts, Integer duration, UUID key) {
        if (testId == null || key == null || parts == null || parts.isEmpty() || parts.size() > 7
                || parts.stream().anyMatch(part -> part == null || part < 1 || part > 7)
                || new HashSet<>(parts).size() != parts.size()
                || duration == null || duration < 5 || duration > 120 || duration % 5 != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid structured attempt request");
        }

        var actor = identity.actor(bearer);
        if (!actor.can("assessment:submit")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        var selectedParts = parts.stream().sorted().toList();
        UUID userId = actor.userId();
        attempts.lockStart(userId, key);
        var existing = attempts.findByUserIdAndIdempotencyKey(userId, key);
        if (existing.isPresent()) {
            Attempt attempt = existing.get();
            if (!testId.equals(attempt.testId) || !duration.equals(attempt.durationMinutes)
                    || !selectedParts.equals(attempt.parts())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used");
            }
            return new StartResult(view(attempt), false);
        }

        var snapshot = quizzes.examSnapshot(testId);
        if (!testId.equals(snapshot.testId()) || snapshot.sections() == null
                || snapshot.title() == null || snapshot.revisionId() == null || snapshot.revision() < 1
                || !("PRO".equals(snapshot.requiredPlan()) || "FREE".equals(snapshot.requiredPlan()))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invalid exam snapshot");
        }

        var entitlement = quizzes.entitlement(userId);
        if ("PRO".equals(snapshot.requiredPlan()) && !"PRO".equals(entitlement.plan())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Premium membership required");
        }
        dailyQuota.reserve(userId, entitlement.dailyLimit());

        var sections = new ArrayList<AttemptView.Section>();
        var selected = snapshot.sections().stream().filter(section -> selectedParts.contains(section.part()))
                .sorted(Comparator.comparingInt(ExamSnapshot.Section::part)).toList();
        if (!selected.stream().map(ExamSnapshot.Section::part).toList().equals(selectedParts)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Missing exam section");
        }

        int position = 1;
        for (var section : selected) {
            int first = position;
            var groups = new ArrayList<AttemptView.Group>();
            for (var group : orderedGroups(section)) {
                var ids = orderedQuestions(group).stream().map(ExamSnapshot.Question::id).toList();
                var documents = group.documents().stream().sorted(Comparator.comparingInt(ExamSnapshot.Document::position))
                        .map(document -> new AttemptView.Document(document.id(), document.position(),
                                document.kind(), document.body(), document.altText(),
                                document.media() == null ? null : document.media().mediaId(),
                                document.media() == null ? null : document.media().contentType())).toList();
                groups.add(new AttemptView.Group(group.id(), group.position(), group.kind(), documents, ids));
                position += ids.size();
            }
            if (position == first) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Empty exam section");
            }
            sections.add(new AttemptView.Section(section.part(), first, position - 1, groups));
        }

        Attempt attempt = attempts.save(Attempt.structured(userId, snapshot, duration, key, sections));
        position = 1;
        for (var section : selected) {
            for (var group : orderedGroups(section)) {
                for (var question : orderedQuestions(group)) {
                    var choices = question.choices();
                    var saved = new AttemptQuestion(attempt.attemptId, question.id(), position++, question.prompt(),
                            choices.get("A"), choices.get("B"), choices.get("C"),
                            section.part() == 2 ? null : choices.get("D"), question.correct(), question.explanation(),
                            null, null, null, group.id());
                    saved.part = section.part();
                    saved.examPosition = question.examPosition();
                    questions.save(saved);
                }
            }
        }
        return new StartResult(view(attempt), true);
    }

    private static List<ExamSnapshot.Group> orderedGroups(ExamSnapshot.Section section) {
        return section.groups().stream().sorted(Comparator.comparingInt(ExamSnapshot.Group::position)).toList();
    }

    private static List<ExamSnapshot.Question> orderedQuestions(ExamSnapshot.Group group) {
        return group.questions().stream().sorted(Comparator.comparingInt(ExamSnapshot.Question::examPosition)).toList();
    }

    @Transactional(readOnly = true)
    public List<AttemptView> mine(String bearer) {
        return attempts.findByUserIdOrderByCreatedAtDesc(identity.requireUser(bearer))
                .stream()
                .map(attempt -> view(attempt, true))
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

        int maxElapsed = attempt.durationMinutes == null ? MAX_PROGRESS_SECONDS
                : attempt.durationMinutes * 60 + PROGRESS_CLOCK_TOLERANCE_SECONDS;
        if (position < 1 || elapsed < 0 || elapsed > maxElapsed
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
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
        questions.save(question);
        return view(attempt);
    }

    @Transactional
    public AttemptView submit(String bearer, UUID attemptId) {
        return submit(bearer, attemptId, false);
    }

    @Transactional
    public AttemptView submit(String bearer, UUID attemptId, boolean timeLimitRequested) {
        UUID userId = identity.requireUser(bearer);
        Attempt attempt = attempts.lockOwn(attemptId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        if (attempt.grade(questions.findByAttemptId(attemptId), timeLimitRequested)) {
            attempts.save(attempt);
            outbox.save(new EventOutbox(attempt));
        }

        return view(attempt);
    }
}
