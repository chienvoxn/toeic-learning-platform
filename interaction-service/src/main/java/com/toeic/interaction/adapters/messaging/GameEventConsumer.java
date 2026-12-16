package com.toeic.interaction.adapters.messaging;

import static com.toeic.interaction.game.core.GameRules.flashcardXp;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import com.toeic.interaction.game.core.GameRules.Source;
import com.toeic.interaction.game.core.GameService;
import com.toeic.interaction.game.core.GameStore.Award;

@Configuration(proxyBeanMethods = false)
class GameEventMessaging {
    static final String QUEUE = "interaction.game-events";
    static final String DLQ = QUEUE + ".dlq";
    static final String DLX = QUEUE + ".dlx";
    static final String ROUTING = "vocabulary.review.completed";

    @Bean
    Declarables gameEventTopology(TopicExchange toeicEvents) {
        var queue = QueueBuilder.durable(QUEUE).deadLetterExchange(DLX).deadLetterRoutingKey(DLQ).build();
        var failed = QueueBuilder.durable(DLQ).build();
        var deadLetters = new DirectExchange(DLX);
        return new Declarables(queue, failed, deadLetters,
                BindingBuilder.bind(queue).to(toeicEvents).with(ROUTING),
                BindingBuilder.bind(failed).to(deadLetters).with(DLQ));
    }
}

@Component
class GameEventConsumer {
    private static final Logger LOG = LoggerFactory.getLogger(GameEventConsumer.class);
    private static final String TYPE = "vocab.review.completed.v1";
    private final GameService game;
    private final ObjectReader json;

    GameEventConsumer(GameService game, ObjectMapper mapper) {
        this.game = game;
        this.json = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    }

    @RabbitListener(queues = GameEventMessaging.QUEUE)
    public void handle(Message message) {
        Award award;
        try {
            award = readAward(json.readTree(message.getBody()));
        } catch (JacksonException | IllegalArgumentException | DateTimeParseException e) {
            LOG.warn("Rejecting malformed vocabulary review event");
            throw new AmqpRejectAndDontRequeueException("Malformed vocabulary review event");
        }
        game.award(award);
    }

    private static Award readAward(JsonNode root) {
        require(root != null && root.isObject() && TYPE.equals(root.path("type").asText())
                && root.path("schemaVersion").isIntegralNumber() && root.path("schemaVersion").canConvertToInt()
                && root.path("schemaVersion").asInt() == 1);
        UUID learner = uuid(root.path("learnerId"));
        UUID eventId = uuid(root.path("eventId"));
        Instant occurredAt = Instant.parse(root.path("occurredAt").asText());
        var payload = root.path("payload");
        UUID card = uuid(payload.path("cardId"));
        uuid(payload.path("deckId"));
        uuid(payload.path("reviewId"));
        require(payload.path("wasNew").isBoolean() && payload.path("wasDue").isBoolean()
                && payload.path("wasDue").asBoolean());
        String key = root.path("activityKey").asText();
        String prefix = "vocab.review:" + learner + ":" + card + ":";
        require(key.startsWith(prefix) && key.substring(prefix.length()).matches("[1-9][0-9]{0,18}"));
        return new Award(eventId, learner, key, Source.FLASHCARD, occurredAt, flashcardXp(payload.path("wasNew").asBoolean()));
    }

    private static UUID uuid(JsonNode field) {
        require(field.isTextual());
        String text = field.asText();
        UUID id = UUID.fromString(text);
        require(id.toString().equalsIgnoreCase(text));
        return id;
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException("Invalid vocabulary event");
        }
    }
}
