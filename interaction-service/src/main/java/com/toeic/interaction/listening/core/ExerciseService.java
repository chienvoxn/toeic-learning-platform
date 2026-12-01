package com.toeic.interaction.listening.core;

import static com.toeic.interaction.listening.core.ExerciseRepository.Status.EXPIRED;
import static com.toeic.interaction.listening.core.ExerciseRepository.Status.IN_PROGRESS;
import static com.toeic.interaction.listening.core.ExerciseRepository.Status.SUBMITTED;

import com.toeic.interaction.listening.core.ExerciseRepository.Answer;
import com.toeic.interaction.listening.core.ExerciseRepository.Attempt;
import com.toeic.interaction.listening.core.ExerciseResults.Detail;
import com.toeic.interaction.listening.core.ExerciseResults.Grade;
import com.toeic.interaction.listening.core.ExerciseResults.HistoryItem;
import com.toeic.interaction.listening.core.ExerciseResults.InProgress;
import com.toeic.interaction.listening.core.ExerciseResults.Prompt;
import com.toeic.interaction.listening.core.ExerciseResults.Start;
import com.toeic.interaction.listening.core.ExerciseResults.Statistics;
import com.toeic.interaction.listening.core.ExerciseResults.Submitted;
import com.toeic.interaction.listening.core.ExerciseResults.Summary;
import com.toeic.interaction.listening.core.ExerciseSnapshotPort.Snapshot;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionOperations;

public final class ExerciseService {
    private static final int PAGE_SIZE = 20;
    private static final Duration RATE_WINDOW = Duration.ofHours(1);
    private static final int CLEANUP_BATCH_SIZE = 500;
    private static final int CLEANUP_MAX_BATCHES = 20;

    private final ExerciseRepository repository;
    private final ExerciseSnapshotPort snapshots;
    private final LessonAccessPort lessonAccess;
    private final ExerciseSettings settings;
    private final TransactionOperations writes;
    private final TransactionOperations reads;
    private final Clock clock;

    public ExerciseService(ExerciseRepository repository, ExerciseSnapshotPort snapshots, LessonAccessPort lessonAccess,
                           ExerciseSettings settings, TransactionOperations writes, TransactionOperations reads,
                           Clock clock) {
        this.repository = repository;
        this.snapshots = snapshots;
        this.lessonAccess = lessonAccess;
        this.settings = settings;
        this.writes = writes;
        this.reads = reads;
        this.clock = clock;
    }

    public record Selection(BigInteger position, String choice) {}

    private record StartDecision(Start result, long retryAfter) {}

    public Start start(UUID userId, UUID lessonId) {
        Snapshot snapshot = snapshots.requireSnapshot(lessonId);
        StartDecision decision = writes.execute(transaction -> startLocked(userId, lessonId, snapshot));
        if (decision.result() == null) {
            // The expiry transition must commit even when a replacement is rate limited.
            throw ListeningException.rateLimited(decision.retryAfter());
        }
        return decision.result();
    }

    private StartDecision startLocked(UUID userId, UUID lessonId, Snapshot snapshot) {
        repository.lockStart(userId);
        Instant now = now();
        var active = repository.findActive(userId, lessonId);
        if (active.isPresent()) {
            Attempt attempt = active.get();
            if (attempt.expiresAt().isAfter(now)) {
                return new StartDecision(new Start(inProgress(attempt, repository.answers(attempt.id())), false), 0);
            }
            repository.expire(attempt.id(), now);
        }

        var window = repository.startWindow(userId, now.minus(RATE_WINDOW));
        if (window.count() >= settings.attemptsPerHour()) {
            Duration remaining = Duration.between(now, window.oldest().plus(RATE_WINDOW));
            long seconds = Math.max(1, remaining.getSeconds() + (remaining.getNano() == 0 ? 0 : 1));
            return new StartDecision(null, seconds);
        }

        Attempt attempt = new Attempt(nextAttemptId(userId, lessonId, now), userId, lessonId, snapshot.lessonVersion(),
                snapshot.title(), snapshot.topic(), snapshot.level(), IN_PROGRESS, snapshot.questions().size(),
                null, now, now.plus(settings.attemptTtlHours(), ChronoUnit.HOURS), null);
        repository.insert(attempt, snapshot.questions());
        return new StartDecision(new Start(inProgress(attempt, repository.answers(attempt.id())), true), 0);
    }

    private UUID nextAttemptId(UUID userId, UUID lessonId, Instant now) {
        // Retention breaks ties by attempt ID. Keep a replacement newer than the previous
        // submission even when both submissions use the same database timestamp.
        long prefix = (now.toEpochMilli() << 16) | 0x7000L;
        var previous = repository.lastSubmittedIdAt(userId, lessonId, now);
        if (previous.isPresent()) {
            long previousPrefix = previous.get().getMostSignificantBits();
            if (Long.compareUnsigned(previousPrefix, prefix) >= 0) {
                long sequence = (previousPrefix & 0xFFF) + 1;
                long milliseconds = (previousPrefix >>> 16) + (sequence >>> 12);
                prefix = (milliseconds << 16) | 0x7000L | (sequence & 0xFFF);
            }
        }
        return new UUID(prefix, UUID.randomUUID().getLeastSignificantBits());
    }

    public Detail detail(UUID userId, UUID attemptId) {
        Attempt found = owned(userId, attemptId, false);
        lessonAccess.requireAccessible(userId, found.lessonId());
        return reads.execute(transaction -> {
            Attempt attempt = owned(userId, attemptId, false);
            rejectExpired(attempt, now());
            List<Answer> answers = repository.answers(attemptId);
            if (attempt.status() == IN_PROGRESS) {
                return inProgress(attempt, answers);
            }
            return new Submitted(attemptId, SUBMITTED.name(), attempt.lessonId(), attempt.lessonTitle(),
                    attempt.startedAt(), attempt.submittedAt(), attempt.correctCount(), attempt.totalQuestions(),
                    score(attempt.correctCount(), attempt.totalQuestions()), answers.stream().map(answer -> {
                        var question = answer.question();
                        return new Grade(question.position(), question.prompt(), question.options(),
                                question.startMs(), question.endMs(), answer.chosen(), question.correctChoice(),
                                answer.correct(), question.explanation());
                    }).toList());
        });
    }

    public Summary submit(UUID userId, UUID attemptId, Supplier<List<Selection>> readSelections) {
        return submit(userId, attemptId, () -> {}, readSelections);
    }

    public Summary submit(UUID userId, UUID attemptId, Runnable permissionCheck,
            Supplier<List<Selection>> readSelections) {
        owned(userId, attemptId, false);
        permissionCheck.run();
        List<Selection> selections = readSelections.get();
        return writes.execute(transaction -> {
            Attempt attempt = owned(userId, attemptId, true);
            Instant now = now();
            rejectExpired(attempt, now);
            List<Answer> answers = repository.answers(attemptId);
            String[] choices = normalize(selections, answers, attempt.totalQuestions());
            if (attempt.status() == SUBMITTED) {
                return repeatSubmission(attempt, answers, choices);
            }

            List<Answer> grades = new ArrayList<>(answers.size());
            int correctCount = 0;
            for (Answer answer : answers) {
                var question = answer.question();
                String choice = choices[question.position() - 1];
                boolean correct = question.correctChoice().equals(choice);
                grades.add(new Answer(question, choice, correct));
                if (correct) {
                    correctCount++;
                }
            }
            if (!repository.submit(attemptId, now, correctCount)) {
                Attempt current = owned(userId, attemptId, true);
                rejectExpired(current, now);
                if (current.status() == SUBMITTED) {
                    return repeatSubmission(current, repository.answers(attemptId), choices);
                }
                throw new IllegalStateException("Attempt submission could not update the locked row");
            }

            repository.saveGrades(attemptId, grades);
            repository.retain(userId, attempt.lessonId(), settings.maxSubmittedPerLesson());
            return summary(attemptId, correctCount, attempt.totalQuestions(), now);
        });
    }

    public PageResult<HistoryItem> history(UUID userId, UUID lessonId, int page) {
        PageResult<Attempt> attempts = reads.execute(tx -> repository.history(userId, lessonId, page, PAGE_SIZE));
        List<HistoryItem> items = attempts.items().stream().map(attempt ->
                new HistoryItem(attempt.id(), attempt.lessonId(), attempt.lessonTitle(), attempt.correctCount(),
                        attempt.totalQuestions(), score(attempt.correctCount(), attempt.totalQuestions()),
                        attempt.submittedAt())).toList();
        return new PageResult<>(items, attempts.total(), page, PAGE_SIZE);
    }

    public Statistics statistics(UUID userId) {
        return ExerciseStatistics.calculate(repository.submitted(userId), settings.maxSubmittedPerLesson());
    }

    public void cleanup() {
        Instant now = now();
        Instant cutoff = now.minus(7, ChronoUnit.DAYS);
        for (int batch = 0; batch < CLEANUP_MAX_BATCHES; batch++) {
            int affected = writes.execute(tx -> repository.cleanupBatch(now, cutoff, CLEANUP_BATCH_SIZE));
            if (affected == 0) {
                return;
            }
        }
    }

    private Attempt owned(UUID userId, UUID attemptId, boolean lock) {
        return repository.findOwned(userId, attemptId, lock)
                .orElseThrow(() -> ListeningException.notFound("Attempt not found"));
    }

    private static void rejectExpired(Attempt attempt, Instant now) {
        if (attempt.status() == EXPIRED || (attempt.status() == IN_PROGRESS && !attempt.expiresAt().isAfter(now))) {
            throw new ListeningException(409, "ATTEMPT_EXPIRED", "Attempt has expired");
        }
    }

    private static String[] normalize(List<Selection> selections, List<Answer> answers, int count) {
        if (answers.size() != count) {
            throw new IllegalStateException("Incomplete exercise snapshot");
        }
        var positions = new HashSet<Integer>();
        for (Selection selection : selections) {
            if (selection.position().signum() <= 0 || selection.position().compareTo(BigInteger.valueOf(count)) > 0) {
                throw ListeningException.validationFailed("position", "Answer position is out of range");
            }
            int position = selection.position().intValueExact();
            if (!positions.add(position)) {
                throw ListeningException.validationFailed("position", "Answer position is duplicated");
            }
            if (selection.choice() != null && !answers.get(position - 1).question().options().containsKey(selection.choice())) {
                throw ListeningException.validationFailed("choice", "Answer choice is unavailable");
            }
        }
        String[] choices = new String[count];
        for (Selection selection : selections) {
            choices[selection.position().intValueExact() - 1] = selection.choice();
        }
        return choices;
    }

    private static Summary repeatSubmission(Attempt attempt, List<Answer> answers, String[] choices) {
        for (Answer answer : answers) {
            if (!java.util.Objects.equals(answer.chosen(), choices[answer.question().position() - 1])) {
                throw new ListeningException(409, "ALREADY_SUBMITTED", "Attempt already has different answers");
            }
        }
        return summary(attempt.id(), attempt.correctCount(), attempt.totalQuestions(), attempt.submittedAt());
    }

    private static InProgress inProgress(Attempt attempt, List<Answer> answers) {
        List<Prompt> questions = answers.stream().map(answer -> {
            var question = answer.question();
            return new Prompt(question.position(), question.prompt(), question.options(), question.startMs(), question.endMs());
        }).toList();
        return new InProgress(attempt.id(), IN_PROGRESS.name(), attempt.expiresAt(), attempt.totalQuestions(), questions);
    }

    private static Summary summary(UUID id, int correctCount, int totalQuestions, Instant submittedAt) {
        return new Summary(id, SUBMITTED.name(), correctCount, totalQuestions, score(correctCount, totalQuestions), submittedAt);
    }

    static BigDecimal score(int correctCount, int totalQuestions) {
        return BigDecimal.valueOf(100L * correctCount).divide(BigDecimal.valueOf(totalQuestions), 1, RoundingMode.HALF_UP);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
