package com.toeic.vocabulary.adapters.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.toeic.vocabulary.core.*;
import com.toeic.vocabulary.core.VocabularyViews.SubmitReviewRequest;
import com.toeic.vocabulary.data.persistence.JdbcReviewOutbox;
import jakarta.persistence.EntityManager;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "auth.jwt-secret=vg-g2-isolated-vocabulary-fixture-key",
        "services.internal-key=vg-g2-isolated-internal-key",
        "toeic.vocabulary.outbox.enabled=false"
})
class VocabularyOutboxIT {
    private static final Instant NOW = Instant.parse("2031-01-02T03:04:05.123456Z");
    private static final UUID CARD = UUID.fromString("c1111111-1111-4111-8111-111111111001");
    private static final UUID LEARNER = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final String ROUTING = "vocabulary.review.completed";
    private static final String EXCHANGE = "toeic.events";

    @Autowired private VocabularyApplicationService service;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private ObjectMapper json;
    @Autowired private RabbitTemplate rabbit;
    @Autowired private CachingConnectionFactory rabbitConnection;
    @MockitoSpyBean private JdbcReviewOutbox outbox;

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedReviewClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @DynamicPropertySource
    static void fixture(DynamicPropertyRegistry properties) {
        String schema = "vocab_outbox_" + UUID.randomUUID().toString().replace("-", "");
        String url = requiredEnv("TOEIC_VOCAB_TEST_DB_URL");
        properties.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?")
                + "currentSchema=" + schema);
        properties.add("spring.datasource.username", () -> requiredEnv("TOEIC_VOCAB_TEST_DB_USER"));
        properties.add("spring.datasource.password", () -> requiredEnv("TOEIC_VOCAB_TEST_DB_PASSWORD"));
        properties.add("spring.flyway.schemas", () -> schema);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> schema);
        properties.add("spring.rabbitmq.port", () -> System.getenv().getOrDefault("VG_G2_RABBIT_PORT", "55672"));
        properties.add("spring.rabbitmq.host", () -> System.getenv().getOrDefault("VG_G2_RABBIT_HOST", "127.0.0.1"));
        properties.add("spring.rabbitmq.virtual-host", () -> "f02_it");
        properties.add("spring.rabbitmq.username", () -> "f02_it");
        properties.add("spring.rabbitmq.password", () -> requiredEnv("F02_RABBIT_PASSWORD"));
        properties.add("spring.rabbitmq.connection-timeout", () -> "500ms");
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Set " + name + " for the isolated fixture");
        }
        return value;
    }

    @BeforeEach
    void clearReviews() {
        jdbc.update("DELETE FROM outbox_events");
        jdbc.update("DELETE FROM review_logs");
        jdbc.update("DELETE FROM learner_card_progress");
    }

    private RabbitAdmin admin;
    private Queue queue;

    @AfterEach
    void removeQueue() {
        if (queue != null) {
            admin.deleteQueue(queue.getName());
        }
    }

    @Test
    void failureAfterReviewWriteRollsBackProgressAndReview() {
        doAnswer(call -> {
            entityManager.flush();
            assertThat(count("review_logs")).isEqualTo(1);
            throw new IllegalStateException("after review write");
        }).when(outboxTarget()).append(any(), any());
        assertThatThrownBy(() -> service.submitReview(LEARNER, request(0)))
                .hasMessage("after review write");
        assertEmptyTransaction();
    }

    @Test
    void failureAfterOutboxWriteRollsBackAllThreeRows() {
        doAnswer(call -> {
            call.callRealMethod();
            entityManager.flush();
            assertThat(count("review_logs")).isEqualTo(1);
            assertThat(count("outbox_events")).isEqualTo(1);
            throw new IllegalStateException("after outbox write");
        }).when(outboxTarget()).append(any(), any());
        assertThatThrownBy(() -> service.submitReview(LEARNER, request(0)))
                .hasMessage("after outbox write");
        assertEmptyTransaction();
    }

    @Test
    void replayAndRejectedReviewsDoNotAppend() {
        SubmitReviewRequest request = request(0);
        service.submitReview(LEARNER, request);
        assertThat(service.submitReview(LEARNER, request).idempotentReplay()).isTrue();
        org.mockito.Mockito.verify(outboxTarget()).append(any(), any());
        assertThatThrownBy(() -> service.submitReview(LEARNER,
                new SubmitReviewRequest(request.requestId(), CARD, ReviewRating.EASY, 0L)))
                .isInstanceOf(RequestIdPayloadMismatchException.class);
        assertThatThrownBy(() -> service.submitReview(LEARNER, request(0))).isInstanceOf(StaleVersionException.class);
        assertThatThrownBy(() -> service.submitReview(LEARNER, request(1))).isInstanceOf(CardNotDueException.class);
        assertThatThrownBy(() -> service.submitReview(LEARNER,
                new SubmitReviewRequest(UUID.randomUUID(), UUID.randomUUID(), ReviewRating.GOOD, 0L)))
                .isInstanceOf(CardNotFoundException.class);
        UUID deck = jdbc.queryForObject("SELECT deck_id FROM flashcards WHERE card_id = ?", UUID.class, CARD);
        jdbc.update("UPDATE decks SET published = false, visibility = 'PRIVATE' WHERE deck_id = ?", deck);
        try {
            assertThatThrownBy(() -> service.submitReview(LEARNER, request(1))).isInstanceOf(DeckOperationException.class);
        } finally {
            jdbc.update("UPDATE decks SET published = true, visibility = 'PUBLIC' WHERE deck_id = ?", deck);
        }
        assertThat(count("outbox_events")).isEqualTo(1);
        org.mockito.Mockito.verify(outboxTarget()).append(any(), any());
    }

    @Test
    void envelopeUsesServerClockAndPostReviewVersion() {
        var result = service.submitReview(LEARNER, request(0));
        assertThat(jdbc.queryForObject("SELECT aggregate_id FROM outbox_events", UUID.class))
                .isEqualTo(jdbc.queryForObject("SELECT progress_id FROM learner_card_progress", UUID.class));
        JsonNode event = onlyEnvelope();
        assertThat(event.size()).isEqualTo(7);
        assertThat(event.path("eventId").asText()).isEqualTo("063aaba3-3480-5874-92c7-28bbff527de0");
        assertThat(event.path("activityKey").asText()).isEqualTo("vocab.review:" + LEARNER + ":" + CARD + ":1");
        assertThat(event.path("type").asText()).isEqualTo("vocab.review.completed.v1");
        assertThat(event.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(event.path("learnerId").asText()).isEqualTo(LEARNER.toString());
        assertThat(Instant.parse(event.path("occurredAt").asText())).isEqualTo(NOW);
        JsonNode payload = event.path("payload");
        assertThat(payload.size()).isEqualTo(5);
        assertThat(payload.path("cardId").asText()).isEqualTo(CARD.toString());
        assertThat(payload.path("deckId").asText()).isEqualTo(
                jdbc.queryForObject("SELECT deck_id::text FROM flashcards WHERE card_id = ?", String.class, CARD));
        assertThat(payload.path("reviewId").asText()).isEqualTo(result.reviewId().toString());
        assertThat(payload.path("wasNew").asBoolean()).isTrue();
        assertThat(payload.path("wasDue").asBoolean()).isTrue();

        jdbc.update("UPDATE learner_card_progress SET due_at = ? WHERE learner_id = ?",
                NOW.minusSeconds(1).atOffset(ZoneOffset.UTC), LEARNER);
        service.submitReview(LEARNER, new SubmitReviewRequest(UUID.randomUUID(), CARD, ReviewRating.EASY, 1L));
        JsonNode later = json.readTree(jdbc.queryForObject(
                "SELECT payload::text FROM outbox_events WHERE payload->>'activityKey' LIKE '%:2'", String.class));
        assertThat(later.path("payload").path("wasNew").isBoolean()).isTrue();
        assertThat(later.path("payload").path("wasNew").asBoolean()).isFalse();
        assertThat(later.path("payload").path("wasDue").asBoolean()).isTrue();
    }

    @Test
    void unroutableConfirmDefersThenRealBrokerReceivesOriginalEnvelope() {
        declareExchange();
        service.submitReview(LEARNER, request(0));
        relay(rabbit, 3000).forward();
        assertDeferred("unroutable");
        bindQueue();
        relay(rabbit, 3000).forward();
        assertThat(rabbit.receive(queue.getName(), 100)).isNull();
        retryNow();
        relay(rabbit, 3000).forward();
        assertDelivery();
        assertThat(outbox.backlog().pending()).isZero();
    }

    @Test
    void missingConfirmRetriesSameIdEvenIfBrokerAlreadyDelivered() {
        bindQueue();
        service.submitReview(LEARNER, request(0));
        RabbitTemplate delayed = mock(RabbitTemplate.class);
        doAnswer(call -> {
            var real = new CorrelationData(UUID.randomUUID().toString());
            rabbit.send(EXCHANGE, ROUTING, call.getArgument(2), real);
            assertThat(real.getFuture().get(3, TimeUnit.SECONDS).ack()).isTrue();
            return null;
        }).when(delayed).send(eq(EXCHANGE), eq(ROUTING), any(Message.class), any(CorrelationData.class));
        relay(delayed, 50).forward();
        assertDeferred("confirm-timeout");
        Message before = rabbit.receive(queue.getName(), 1000);
        assertThat(before).isNotNull();
        retryNow();
        relay(rabbit, 3000).forward();
        assertThat(assertDelivery().getMessageProperties().getMessageId())
                .isEqualTo(before.getMessageProperties().getMessageId());
        assertThat(count("review_logs")).isEqualTo(1);
        assertThat(count("outbox_events")).isEqualTo(1);
    }

    @Test
    void relaySkipsLockedRowWhileFirstWorkerAwaitsConfirm() throws Exception {
        bindQueue();
        service.submitReview(LEARNER, request(0));
        RabbitTemplate delayed = mock(RabbitTemplate.class);
        var firstInSend = new CountDownLatch(1);
        var allowConfirm = new CountDownLatch(1);
        doAnswer(call -> {
            firstInSend.countDown();
            assertThat(allowConfirm.await(8, TimeUnit.SECONDS)).isTrue();
            rabbit.send(EXCHANGE, ROUTING, call.getArgument(2), call.getArgument(3));
            return null;
        }).when(delayed).send(eq(EXCHANGE), eq(ROUTING), any(Message.class), any(CorrelationData.class));
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> relay(delayed, 3000).forward());
            try {
                assertThat(firstInSend.await(4, TimeUnit.SECONDS)).isTrue();
                assertThat(published()).isFalse();
                workers.submit(() -> relay(rabbit, 3000).forward()).get(3, TimeUnit.SECONDS);
                assertThat(rabbit.receive(queue.getName(), 100)).isNull();
            } finally {
                allowConfirm.countDown();
            }
            first.get(5, TimeUnit.SECONDS);
        }
        assertDelivery();
    }

    @Test
    void disconnectedPublisherDoesNotBlockReviewAndRetriesAfterReconnect() throws Exception {
        bindQueue();
        int originalPort = rabbitConnection.getPort();
        try (var blocked = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            rabbitConnection.getRabbitConnectionFactory().setHandshakeTimeout(500);
            rabbitConnection.setAddresses("127.0.0.1:" + blocked.getLocalPort());
            rabbitConnection.resetConnection();
            var accepted = service.submitReview(LEARNER, request(0));
            assertThat(accepted.version()).isEqualTo(1);
            assertThat(accepted.reviewedAt()).isEqualTo(NOW);
            relay(rabbit, 3000).forward();
            assertDeferred("publish-failed");
            Thread.sleep(1100);
            assertThat(outbox.backlog().oldestSeconds()).isPositive();
        } finally {
            rabbitConnection.setAddresses(rabbitConnection.getHost() + ":" + originalPort);
            rabbitConnection.resetConnection();
        }
        try (var scheduler = Executors.newSingleThreadScheduledExecutor()) {
            var polls = scheduler.scheduleWithFixedDelay(relay(rabbit, 3000)::forward, 0, 200, TimeUnit.MILLISECONDS);
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!published() && System.nanoTime() < deadline) {
                    Thread.sleep(50);
                }
                assertDelivery();
                assertThat(outbox.backlog()).isEqualTo(new JdbcReviewOutbox.Backlog(0, 0));
            } finally {
                polls.cancel(false);
            }
        }
    }

    @Test
    void interactionConsumerAwardsXpFromRelayEnvelopeWithoutDeadLettering() throws Exception {
        Path jar = Path.of(requiredEnv("VG_G2_INTERACTION_JAR")).toAbsolutePath();
        assertThat(jar).isRegularFile();
        String dbUrl = requiredEnv("TOEIC_VOCAB_TEST_DB_URL");
        String dbUser = requiredEnv("TOEIC_VOCAB_TEST_DB_USER");
        String dbPassword = requiredEnv("TOEIC_VOCAB_TEST_DB_PASSWORD");
        String interactionDb = "vg_g2_interaction_" + UUID.randomUUID().toString().replace("-", "");
        String interactionUrl = dbUrl.replaceFirst("/[^/?]+(?=\\?|$)", "/" + interactionDb);
        assertThat(interactionUrl).isNotEqualTo(dbUrl);
        var databaseAdmin = new JdbcTemplate(new DriverManagerDataSource(dbUrl, dbUser, dbPassword));
        var ledger = new JdbcTemplate(new DriverManagerDataSource(interactionUrl, dbUser, dbPassword));
        var broker = new RabbitAdmin(rabbit);
        String queueName = "interaction.game-events";
        String deadLetters = queueName + ".dlq";
        assertThat(broker.getQueueInfo(queueName)).isNull();
        Path log = Files.createTempFile("vg-g2-interaction-", ".log");
        databaseAdmin.execute("CREATE DATABASE " + interactionDb);
        Process interaction = null;
        try {
            var command = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
                    "-Xmx256m", "-jar", jar.toString(), "--server.port=0");
            var env = command.environment();
            env.put("DB_URL", interactionUrl);
            env.put("DB_USER", dbUser);
            env.put("DB_PASSWORD", dbPassword);
            env.put("JWT_SECRET", "vg-g2-isolated-interaction-fixture-key");
            env.put("INTERNAL_SERVICE_KEY", "vg-g2-isolated-internal-key");
            env.put("RABBIT_HOST", rabbitConnection.getHost());
            env.put("RABBIT_USER", "f02_it");
            env.put("RABBIT_PASSWORD", requiredEnv("F02_RABBIT_PASSWORD"));
            env.put("SPRING_RABBITMQ_PORT", Integer.toString(rabbitConnection.getPort()));
            env.put("SPRING_RABBITMQ_VIRTUAL_HOST", "f02_it");
            interaction = command.redirectErrorStream(true).redirectOutput(log.toFile()).start();
            Process running = interaction;
            awaitCondition(() -> {
                assertThat(running.isAlive()).as("Interaction startup log at %s", log).isTrue();
                var info = broker.getQueueInfo(queueName);
                return info != null && info.getConsumerCount() == 1;
            }, 60, "Interaction GameEventConsumer listening on " + queueName + ", log at " + log);

            UUID learner = UUID.randomUUID();
            service.submitReview(learner, request(0));
            UUID eventId = UUID.fromString(onlyEnvelope().path("eventId").asText());
            relay(rabbit, 3000).forward();
            assertThat(published()).isTrue();
            awaitCondition(() -> ledger.queryForObject(
                    "SELECT count(*) FROM xp_ledger WHERE event_id = ?", Integer.class, eventId) == 1,
                    10, "Interaction ledger entry for " + eventId);

            assertThat(ledger.queryForMap("""
                    SELECT learner_id, activity_key, source, xp_awarded FROM xp_ledger WHERE event_id = ?
                    """, eventId)).containsEntry("learner_id", learner)
                    .containsEntry("activity_key", "vocab.review:" + learner + ":" + CARD + ":1")
                    .containsEntry("source", "FLASHCARD")
                    .containsEntry("xp_awarded", 8);
            assertThat(broker.getQueueInfo(deadLetters)).isNotNull();
            assertThat(rabbit.receive(deadLetters, 500)).isNull();
        } finally {
            if (interaction != null) {
                interaction.destroy();
                if (!interaction.waitFor(10, TimeUnit.SECONDS)) {
                    interaction.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
                }
            }
            broker.deleteQueue(queueName);
            broker.deleteQueue(deadLetters);
            broker.deleteExchange(queueName + ".dlx");
            databaseAdmin.execute("DROP DATABASE " + interactionDb);
        }
        Files.deleteIfExists(log);
    }

    private static void awaitCondition(BooleanSupplier condition, int seconds, String expectation)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        do {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Timed out waiting for " + expectation);
    }

    private void declareExchange() {
        admin = new RabbitAdmin(rabbit);
        admin.declareExchange(new TopicExchange(EXCHANGE, true, false));
    }

    private void bindQueue() {
        declareExchange();
        queue = new Queue("vg-g2." + UUID.randomUUID(), false, false, false);
        admin.declareQueue(queue);
        admin.declareBinding(BindingBuilder.bind(queue).to(new TopicExchange(EXCHANGE, true, false)).with(ROUTING));
    }

    private VocabularyOutboxRelay relay(RabbitTemplate template, long timeout) {
        return new VocabularyOutboxRelay(outbox, template, transactions, timeout);
    }

    private Message assertDelivery() {
        assertThat(jdbc.queryForObject("SELECT last_error FROM outbox_events", String.class)).isNull();
        assertThat(published()).isTrue();
        Message delivery = rabbit.receive(queue.getName(), 2000);
        assertThat(delivery).isNotNull();
        var properties = delivery.getMessageProperties();
        assertThat(properties.getReceivedExchange()).isEqualTo(EXCHANGE);
        assertThat(properties.getReceivedRoutingKey()).isEqualTo(ROUTING);
        assertThat(properties.getContentType()).isEqualTo(MessageProperties.CONTENT_TYPE_JSON);
        assertThat(json.readTree(delivery.getBody())).isEqualTo(onlyEnvelope());
        assertThat(rabbit.receive(queue.getName(), 100)).isNull();
        return delivery;
    }

    private boolean published() {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events", Boolean.class));
    }

    private void assertDeferred(String error) {
        assertThat(published()).isFalse();
        assertThat(jdbc.queryForObject("SELECT attempts FROM outbox_events", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_error FROM outbox_events", String.class)).isEqualTo(error);
        assertThat(jdbc.queryForObject("SELECT next_attempt_at > created_at FROM outbox_events", Boolean.class)).isTrue();
    }

    private void retryNow() {
        jdbc.update("UPDATE outbox_events SET next_attempt_at = clock_timestamp()");
    }

    private JsonNode onlyEnvelope() {
        return json.readTree(jdbc.queryForObject("SELECT payload::text FROM outbox_events", String.class));
    }

    private JdbcReviewOutbox outboxTarget() {
        return AopTestUtils.getUltimateTargetObject(outbox);
    }

    private void assertEmptyTransaction() {
        assertThat(count("review_logs")).isZero();
        assertThat(count("learner_card_progress")).isZero();
        assertThat(count("outbox_events")).isZero();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private SubmitReviewRequest request(long version) {
        return new SubmitReviewRequest(UUID.randomUUID(), CARD, ReviewRating.GOOD, version);
    }
}
