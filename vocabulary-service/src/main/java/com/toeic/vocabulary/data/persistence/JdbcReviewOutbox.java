package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.ReviewCompletedEvent;
import com.toeic.vocabulary.core.ReviewOutbox;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcReviewOutbox implements ReviewOutbox {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcReviewOutbox(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID progressId, ReviewCompletedEvent event) {
        jdbc.update("""
                INSERT INTO outbox_events (event_id, aggregate_type, aggregate_id, event_type,
                                           routing_key, payload, occurred_at)
                VALUES (?, 'learner_card_progress', ?, ?, ?, CAST(? AS jsonb), ?)
                ON CONFLICT (event_id) DO NOTHING
                """, event.eventId(), progressId, event.type(), ReviewCompletedEvent.ROUTING_KEY,
                json.writeValueAsString(event), event.occurredAt().atOffset(ZoneOffset.UTC));
    }

    public record PendingEvent(UUID id, String routingKey, String payload, int attempts) {}

    public PendingEvent lockNext() {
        return jdbc.query("""
                SELECT event_id, routing_key, payload, attempts FROM outbox_events
                WHERE published_at IS NULL AND next_attempt_at <= now()
                ORDER BY next_attempt_at, event_id
                LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new PendingEvent(rs.getObject("event_id", UUID.class),
                rs.getString("routing_key"), rs.getString("payload"), rs.getInt("attempts")))
                .stream().findFirst().orElse(null);
    }

    public void markPublished(UUID id) {
        jdbc.update("UPDATE outbox_events SET published_at = clock_timestamp(), last_error = NULL WHERE event_id = ?", id);
    }

    public void defer(PendingEvent event, String error) {
        long delaySeconds = Math.min(120, 2L << Math.min(event.attempts(), 6));
        jdbc.update("""
                UPDATE outbox_events SET attempts = attempts + 1, last_error = ?,
                    next_attempt_at = clock_timestamp() + make_interval(secs => ?)
                WHERE event_id = ?
                """, error, (double) delaySeconds, event.id());
    }

    public record Backlog(long pending, long oldestSeconds) {}

    public Backlog backlog() {
        return jdbc.queryForObject("""
                SELECT count(*) AS pending,
                    GREATEST(0, EXTRACT(EPOCH FROM clock_timestamp() - min(created_at)))::bigint AS oldest_seconds
                FROM outbox_events WHERE published_at IS NULL
                """, (rs, row) -> new Backlog(rs.getLong("pending"), rs.getLong("oldest_seconds")));
    }
}
