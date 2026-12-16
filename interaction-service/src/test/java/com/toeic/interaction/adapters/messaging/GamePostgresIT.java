package com.toeic.interaction.adapters.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import com.toeic.interaction.game.core.GameEventIds;
import com.toeic.interaction.game.core.GameRules;
import com.toeic.interaction.game.core.GameRules.Source;
import com.toeic.interaction.game.core.GameService;
import com.toeic.interaction.game.core.GameStore.Award;
import com.toeic.interaction.game.data.JdbcGameStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class GamePostgresIT {
    private static final LocalDate TODAY = LocalDate.now(GameRules.ZONE);
    private static final Instant MIDNIGHT = TODAY.atStartOfDay(GameRules.ZONE).toInstant();
    private static final Instant NOW = MIDNIGHT.plusSeconds(60);
    private static final String SCHEMA = "game_" + UUID.randomUUID().toString().replace("-", "");
    private static AnnotationConfigApplicationContext context;
    private static JdbcTemplate jdbc;
    private static GameService game;
    private static GameEventConsumer consumer;

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Transactions {}

    @BeforeAll
    static void configure() {
        String url = System.getenv("TOEIC_INTERACTION_TEST_DB_URL");
        String user = System.getenv("TOEIC_INTERACTION_TEST_DB_USER");
        String password = System.getenv("TOEIC_INTERACTION_TEST_DB_PASSWORD");
        assertThat(url).matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        assertThat(user).isNotBlank();
        assertThat(password).isNotNull();
        Flyway.configure().dataSource(url, user, password).schemas(SCHEMA).load().migrate();
        var source = new DriverManagerDataSource(url + "?currentSchema=" + SCHEMA, user, password);
        jdbc = new JdbcTemplate(source);
        context = new AnnotationConfigApplicationContext();
        context.register(Transactions.class, GameService.class, JdbcGameStore.class);
        context.registerBean(JdbcTemplate.class, () -> jdbc);
        context.registerBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC));
        context.registerBean(PlatformTransactionManager.class, () -> new JdbcTransactionManager(source));
        context.refresh();
        game = context.getBean(GameService.class);
        consumer = new GameEventConsumer(game, JsonMapper.builder().build());
    }

    @AfterAll
    static void cleanup() {
        if (context != null) {
            context.close();
        }
        if (jdbc != null) {
            jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void twoConcurrentConsumersProcessTheSameDeliveryOnlyOnce() throws Exception {
        UUID learner = UUID.randomUUID();
        Award award = review(learner, NOW, false);
        Message delivery = wire(award, false, true);
        concurrent(() -> consumer.handle(delivery), () -> consumer.handle(delivery));
        assertThat(game.profile(learner).totalXp()).isEqualTo(5);
        assertThat(game.ledger(learner, 0, 100)).hasSize(1);
    }

    @Test
    void sameActivityWithDifferentEventIdCannotEarnAgain() {
        UUID learner = UUID.randomUUID();
        Award original = review(learner, NOW, false);
        Award repeated = new Award(UUID.randomUUID(), learner, original.activityKey(), Source.FLASHCARD, NOW, 5);
        consumer.handle(wire(original, false, true));
        consumer.handle(wire(repeated, false, true));
        assertThat(game.profile(learner).todayXp()).isEqualTo(5);
        assertThat(game.ledger(learner, 0, 100)).hasSize(1);
        assertThatThrownBy(() -> new JdbcGameStore(jdbc).append(repeated, 5, TODAY, NOW))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void acceptedReviewRatingsDoNotAlterXpAndNotDueIsRejected() {
        UUID learner = UUID.randomUUID();
        var again = wire(review(learner, NOW, false), false, true);
        var easy = wire(review(learner, NOW, false), false, true);
        consumer.handle(withRating(again, "AGAIN"));
        consumer.handle(withRating(easy, "EASY"));
        assertThatThrownBy(() -> consumer.handle(wire(review(learner, NOW, false), false, false)))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(game.ledger(learner, 0, 100)).extracting(entry -> entry.xpAwarded()).containsExactly(5, 5);
    }

    @Test
    void capGrantsRemainingXpAndRecordsZeroXpBeyondCap() {
        UUID learner = UUID.randomUUID();
        IntStream.range(0, 20).forEach(i -> game.award(review(learner, NOW, true)));
        var profile = game.profile(learner);
        assertThat(profile.todayXp()).isEqualTo(150);
        assertThat(profile.totalXp()).isEqualTo(175);
        assertThat(profile.level()).isEqualTo(2);
        assertThat(game.ledger(learner, 0, 100)).hasSize(21)
                .anySatisfy(entry -> assertThat(entry.xpAwarded()).isEqualTo(6))
                .anySatisfy(entry -> assertThat(entry.xpAwarded()).isZero());
    }

    @Test
    void listeningAndFlashcardsHaveSeparateCaps() {
        UUID learner = UUID.randomUUID();
        var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        IntStream.range(0, 5).forEach(i -> transaction.executeWithoutResult(status ->
                game.awardListening(learner, UUID.randomUUID(), NOW, 4, 5)));
        game.award(review(learner, NOW, true));
        assertThat(game.profile(learner).todayXp()).isEqualTo(128);
        assertThat(game.profile(learner).totalXp()).isEqualTo(153);
        assertThat(game.ledger(learner, 0, 100).stream()
                .filter(entry -> entry.source() == Source.LISTENING_EXERCISE)
                .map(entry -> entry.xpAwarded())).containsExactlyInAnyOrder(30, 30, 30, 30, 0);
    }

    @Test
    void twoThreadsCrossingDailyGoalAwardBonusOnce() throws Exception {
        UUID learner = UUID.randomUUID();
        game.setGoal(learner, 20);
        game.award(review(learner, NOW, true));
        game.award(review(learner, NOW, true));
        concurrent(() -> game.award(review(learner, NOW, false)), () -> game.award(review(learner, NOW, false)));
        assertThat(game.profile(learner).totalXp()).isEqualTo(51);
        assertThat(game.ledger(learner, 0, 100).stream().filter(row -> row.source() == Source.DAILY_GOAL)).hasSize(1);
    }

    @Test
    void midnightUsesProducerDayAndLateEventsDoNotExtendStreak() {
        UUID learner = UUID.randomUUID();
        game.award(review(learner, MIDNIGHT.minusSeconds(60), false));
        assertThat(game.ledger(learner, 0, 100).getFirst().dayLocal()).isEqualTo(TODAY.minusDays(1));
        assertThat(game.profile(learner).todayXp()).isZero();
        assertThat(game.profile(learner).currentStreak()).isEqualTo(1);
        game.award(review(learner, NOW.minus(Duration.ofHours(48)).minusSeconds(1), false));
        assertThat(game.profile(learner).totalXp()).isEqualTo(10);
        assertThat(game.profile(learner).currentStreak()).isEqualTo(1);
        assertThat(activeDays(learner)).containsExactly(TODAY.minusDays(1));
    }

    @Test
    void outOfOrderDayRepairsGapWithin48Hours() {
        UUID learner = UUID.randomUUID();
        game.award(review(learner, NOW.minus(Duration.ofHours(48)), false));
        game.award(review(learner, NOW, false));
        assertThat(game.profile(learner).currentStreak()).isEqualTo(1);
        game.award(review(learner, NOW.minus(Duration.ofHours(24)), false));
        assertThat(game.profile(learner).currentStreak()).isEqualTo(3);
        assertThat(game.profile(learner).longestStreak()).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT current_streak FROM learner_game_state WHERE learner_id = ?", Integer.class, learner))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT longest_streak FROM learner_game_state WHERE learner_id = ?", Integer.class, learner))
                .isEqualTo(3);
        assertThat(game.profile(learner).badges()).extracting(badge -> badge.code()).contains("STREAK_3");
    }

    @Test
    void twoDevicesWithTwentyFourDistinctReviewsAndDuplicatesMatchSerialProcessing() throws Exception {
        UUID learner = UUID.randomUUID();
        UUID serial = UUID.randomUUID();
        List<Award> events = IntStream.range(0, 24)
                .mapToObj(i -> review(learner, NOW, i % 2 == 0)).toList();
        concurrent(() -> events.subList(0, 12).forEach(event -> {
            game.award(event);
            game.award(event);
        }), () -> events.subList(12, 24).forEach(event -> {
            game.award(event);
            game.award(event);
        }));
        IntStream.range(0, 24).forEach(i -> game.award(review(serial, NOW, i % 2 == 0)));
        assertThat(game.profile(learner)).isEqualTo(game.profile(serial));
        assertThat(game.ledger(learner, 0, 100)).hasSize(25);
    }

    @Test
    void awardHoldsLearnerAdvisoryLockUntilCommit() throws Exception {
        UUID learner = UUID.randomUUID();
        var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        var gate = new CyclicBarrier(2);
        concurrent(() -> transaction.executeWithoutResult(status -> {
            game.award(review(learner, NOW, false));
            rendezvous(gate);
            rendezvous(gate);
        }), () -> {
            rendezvous(gate);
            try {
                Boolean acquired = transaction.execute(status -> jdbc.queryForObject(
                        "SELECT pg_try_advisory_xact_lock(hashtextextended(?::text, 65517))", Boolean.class, learner));
                assertThat(acquired).isFalse();
            } finally {
                rendezvous(gate);
            }
        });
    }

    @Test
    void failureAfterLedgerInsertRollsBackAndSameDeliveryCanRetry() {
        UUID learner = UUID.randomUUID();
        Award event = review(learner, NOW, false);
        Message delivery = wire(event, false, true);
        jdbc.execute("ALTER TABLE learner_game_state ADD CONSTRAINT fault_game_state CHECK (learner_id <> '"
                + learner + "'::uuid)");
        try {
            assertThatThrownBy(() -> consumer.handle(delivery)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM game_processed_events WHERE event_id = ?",
                    Long.class, event.eventId())).isZero();
            assertThat(game.ledger(learner, 0, 100)).isEmpty();
            assertThat(game.profile(learner).todayXp()).isZero();
            assertThat(activeDays(learner)).isEmpty();
        } finally {
            jdbc.execute("ALTER TABLE learner_game_state DROP CONSTRAINT fault_game_state");
        }
        consumer.handle(delivery);
        assertThat(game.profile(learner).totalXp()).isEqualTo(5);
    }

    @Test
    void malformedMessageIsRejectedWithoutRequeueAndNextDeliverySucceeds() {
        UUID learner = UUID.randomUUID();
        assertThatThrownBy(() -> consumer.handle(new Message("{}".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        consumer.handle(wire(review(learner, NOW, true), true, true));
        assertThat(game.profile(learner).totalXp()).isEqualTo(8);
    }

    @Test
    void dictationCannotCreateXpOrActiveDays() {
        UUID learner = UUID.randomUUID();
        var candidate = wire(review(learner, NOW, false), false, true);
        String json = new String(candidate.getBody(), StandardCharsets.UTF_8)
                .replace("vocab.review.completed.v1", "listening.dictation.completed.v1");
        assertThatThrownBy(() -> consumer.handle(new Message(json.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(game.profile(learner).totalXp()).isZero();
        assertThat(game.ledger(learner, 0, 100)).isEmpty();
        assertThat(activeDays(learner)).isEmpty();
    }

    private static List<LocalDate> activeDays(UUID learner) {
        return jdbc.query("SELECT day_local FROM learner_active_day WHERE learner_id = ? ORDER BY day_local",
                (row, i) -> row.getObject(1, LocalDate.class), learner);
    }

    private static Award review(UUID learner, Instant time, boolean wasNew) {
        String key = "vocab.review:" + learner + ":" + UUID.randomUUID() + ":1";
        return new Award(GameEventIds.forActivity(key), learner, key, Source.FLASHCARD, time,
                GameRules.flashcardXp(wasNew));
    }

    private static Message wire(Award event, boolean wasNew, boolean due) {
        return new Message("""
                {"eventId":"%s","type":"vocab.review.completed.v1","schemaVersion":1,"occurredAt":"%s",
                 "learnerId":"%s","activityKey":"%s","payload":{
                   "cardId":"%s","deckId":"%s","reviewId":"%s","wasNew":%s,"wasDue":%s}}
                """.formatted(event.eventId(), event.occurredAt(), event.learnerId(), event.activityKey(),
                event.activityKey().split(":")[2], UUID.randomUUID(), UUID.randomUUID(), wasNew, due)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static Message withRating(Message message, String rating) {
        String json = new String(message.getBody(), StandardCharsets.UTF_8)
                .replace("\"wasDue\":true", "\"wasDue\":true,\"rating\":\"" + rating + "\"");
        return new Message(json.getBytes(StandardCharsets.UTF_8));
    }

    private static void concurrent(Runnable first, Runnable second) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = List.<Callable<Void>>of(() -> { rendezvous(start); first.run(); return null; },
                    () -> { rendezvous(start); second.run(); return null; });
            var futures = tasks.stream().map(pool::submit).toList();
            for (var future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }
    }

    private static void rendezvous(CyclicBarrier barrier) {
        try {
            barrier.await(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Concurrent transactions did not rendezvous", e);
        }
    }
}
