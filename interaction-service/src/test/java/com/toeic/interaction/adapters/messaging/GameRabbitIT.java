package com.toeic.interaction.adapters.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.toeic.interaction.game.core.GameEventIds;
import com.toeic.interaction.game.core.GameService;
import com.toeic.interaction.game.data.JdbcGameStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

class GameRabbitIT {
    @Test
    void deadLettersInvalidEnvelopeAndRedeliversRolledBackAward() throws Exception {
        String pgPassword = System.getenv("F02_POSTGRES_PASSWORD");
        String rabbitPassword = System.getenv("F02_RABBIT_PASSWORD");
        assertThat(pgPassword).isNotBlank();
        assertThat(rabbitPassword).isNotBlank();
        String schema = "game_wire_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:postgresql://127.0.0.1:55432/f02_it";
        Flyway.configure().dataSource(url, "f02_it", pgPassword).schemas(schema).load().migrate();
        var source = new DriverManagerDataSource(url + "?currentSchema=" + schema, "f02_it", pgPassword);
        var jdbc = new JdbcTemplate(source);
        var connection = new CachingConnectionFactory("127.0.0.1", 55672);
        connection.setUsername("f02_it");
        connection.setPassword(rabbitPassword);
        connection.setVirtualHost("f02_it");
        var admin = new RabbitAdmin(connection);
        var listener = new SimpleMessageListenerContainer(connection);
        UUID learner = UUID.randomUUID();
        UUID card = UUID.randomUUID();
        Instant now = Instant.now();
        String key = "vocab.review:" + learner + ":" + card + ":1";
        UUID eventId = GameEventIds.forActivity(key);
        var failed = new CountDownLatch(1);
        var retry = new CountDownLatch(1);
        var committed = new CountDownLatch(1);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(GamePostgresIT.Transactions.class, GameService.class, JdbcGameStore.class);
            context.registerBean(JdbcTemplate.class, () -> jdbc);
            context.registerBean(Clock.class, () -> Clock.fixed(now, ZoneOffset.UTC));
            context.registerBean(PlatformTransactionManager.class, () -> new JdbcTransactionManager(source));
            context.refresh();
            var game = context.getBean(GameService.class);
            var consumer = new GameEventConsumer(game, JsonMapper.builder().build());
            var events = new TopicExchange("toeic.events");
            var topology = new GameEventMessaging().gameEventTopology(events);
            admin.declareExchange(events);
            topology.getDeclarablesByType(Exchange.class).forEach(admin::declareExchange);
            topology.getDeclarablesByType(Queue.class).forEach(admin::declareQueue);
            topology.getDeclarablesByType(Binding.class).forEach(admin::declareBinding);
            listener.setQueueNames(GameEventMessaging.QUEUE);
            listener.setMessageListener((MessageListener) message -> {
                try {
                    consumer.handle(message);
                    if (Boolean.TRUE.equals(message.getMessageProperties().isRedelivered())) {
                        committed.countDown();
                    }
                } catch (DataIntegrityViolationException e) {
                    failed.countDown();
                    await(retry);
                    throw e;
                }
            });
            listener.start();
            var rabbit = new RabbitTemplate(connection);
            rabbit.send(events.getName(), GameEventMessaging.ROUTING, message("{}"));
            Message rejected = rabbit.receive(GameEventMessaging.DLQ, 8000);
            assertThat(rejected).isNotNull();
            assertThat(rejected.getBody()).isEqualTo("{}".getBytes(StandardCharsets.UTF_8));

            jdbc.execute("ALTER TABLE learner_game_state ADD CONSTRAINT wire_fault CHECK (total_xp = 0)");
            rabbit.send(events.getName(), GameEventMessaging.ROUTING, message("""
                    {"eventId":"%s","type":"vocab.review.completed.v1","schemaVersion":1,"occurredAt":"%s",
                     "learnerId":"%s","activityKey":"%s","payload":{
                        "cardId":"%s","deckId":"%s","reviewId":"%s","wasNew":false,"wasDue":true}}
                    """.formatted(eventId, now, learner, key, card, UUID.randomUUID(), UUID.randomUUID())));
            await(failed);
            assertThat(game.ledger(learner, 0, 10)).isEmpty();
            assertThat(game.profile(learner).todayXp()).isZero();
            jdbc.execute("ALTER TABLE learner_game_state DROP CONSTRAINT wire_fault");
            retry.countDown();
            await(committed);
            assertThat(game.ledger(learner, 0, 10)).hasSize(1);
            assertThat(game.profile(learner).totalXp()).isEqualTo(5);
        } finally {
            retry.countDown();
            listener.destroy();
            try {
                admin.deleteQueue(GameEventMessaging.QUEUE);
                admin.deleteQueue(GameEventMessaging.DLQ);
                admin.deleteExchange(GameEventMessaging.DLX);
            } finally {
                connection.destroy();
                jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for broker delivery", e);
        }
    }
}
