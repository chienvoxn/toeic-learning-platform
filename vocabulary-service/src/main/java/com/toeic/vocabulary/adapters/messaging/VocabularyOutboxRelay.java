package com.toeic.vocabulary.adapters.messaging;

import com.toeic.vocabulary.data.persistence.JdbcReviewOutbox;
import com.toeic.vocabulary.data.persistence.JdbcReviewOutbox.PendingEvent;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "toeic.vocabulary.outbox.enabled", havingValue = "true", matchIfMissing = true)
class VocabularyOutboxMessaging {
    @Bean
    TopicExchange vocabularyEvents() {
        return new TopicExchange(VocabularyOutboxRelay.EXCHANGE, true, false);
    }

    @Bean
    VocabularyOutboxRelay vocabularyOutboxRelay(JdbcReviewOutbox outbox, RabbitTemplate rabbit,
                                               PlatformTransactionManager transactions,
                                               @Value("${toeic.vocabulary.outbox.confirm-timeout-ms:3000}") long timeoutMs) {
        return new VocabularyOutboxRelay(outbox, rabbit, transactions, timeoutMs);
    }
}

public class VocabularyOutboxRelay {
    static final String EXCHANGE = "toeic.events";
    private static final Logger log = LoggerFactory.getLogger(VocabularyOutboxRelay.class);
    private static final int BATCH_LIMIT = 10;
    private final JdbcReviewOutbox outbox;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate transaction;
    private final long timeoutMs;

    VocabularyOutboxRelay(JdbcReviewOutbox outbox, RabbitTemplate rabbit,
                          PlatformTransactionManager transactions, long timeoutMs) {
        Assert.isTrue(timeoutMs > 0, "Publisher confirm timeout must be positive");
        this.outbox = outbox;
        this.rabbit = rabbit;
        this.transaction = new TransactionTemplate(transactions);
        this.timeoutMs = timeoutMs;
    }

    @Scheduled(fixedDelayString = "${toeic.vocabulary.outbox.delay-ms:2000}")
    public void forward() {
        try {
            for (int i = 0; i < BATCH_LIMIT; i++) {
                if (!Boolean.TRUE.equals(transaction.execute(status -> forwardNext()))) {
                    break;
                }
            }
            var backlog = outbox.backlog();
            if (backlog.pending() > 0) {
                log.warn("Vocabulary outbox pending={} oldestSeconds={}", backlog.pending(), backlog.oldestSeconds());
            }
        } catch (RuntimeException ex) {
            log.warn("Vocabulary outbox poll failed ({})", ex.getClass().getSimpleName());
        }
    }

    private boolean forwardNext() {
        PendingEvent event = outbox.lockNext();
        if (event == null) {
            return false;
        }

        String error = publish(event);
        if (error != null) {
            outbox.defer(event, error);
            return false;
        }
        outbox.markPublished(event.id());
        return true;
    }

    private String publish(PendingEvent event) {
        var correlation = new CorrelationData(UUID.randomUUID().toString());
        var message = MessageBuilder.withBody(event.payload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setMessageId(event.id().toString())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
        try {
            rabbit.send(EXCHANGE, event.routingKey(), message, correlation);
            var confirm = correlation.getFuture().get(timeoutMs, TimeUnit.MILLISECONDS);
            if (correlation.getReturned() != null) {
                return "unroutable";
            }
            return confirm.ack() ? null : "negative-confirm";
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "interrupted";
        } catch (TimeoutException ex) {
            return "confirm-timeout";
        } catch (ExecutionException | RuntimeException ex) {
            return "publish-failed";
        }
    }
}
