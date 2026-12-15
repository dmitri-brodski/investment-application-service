package investment.applications.persistence;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ApplicationOutbox {
    private final JdbcClient jdbc;

    public Optional<PendingEvent> lockNext() {
        return jdbc.sql("""
                SELECT event_id, application_id, event_type, schema_version, payload::text, publication_attempts
                FROM application_outbox
                WHERE published_at IS NULL
                    AND (next_publication_at IS NULL OR next_publication_at <= statement_timestamp())
                ORDER BY occurred_at, event_id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """).query((row, index) -> new PendingEvent(
                row.getObject("event_id", UUID.class), row.getObject("application_id", UUID.class),
                row.getString("event_type"), row.getInt("schema_version"), row.getString("payload"),
                row.getInt("publication_attempts"))).optional();
    }

    public void markPublished(UUID eventId, int attempt) {
        jdbc.sql("""
                UPDATE application_outbox
                SET published_at = clock_timestamp(), publication_attempts = :attempt, next_publication_at = NULL
                WHERE event_id = :eventId
                """).param("eventId", eventId).param("attempt", attempt).update();
    }

    public void scheduleRetry(UUID eventId, int attempt, Duration delay) {
        jdbc.sql("""
                UPDATE application_outbox
                SET publication_attempts = :attempt,
                    next_publication_at = clock_timestamp() + (:delayMillis * interval '1 millisecond')
                WHERE event_id = :eventId
                """).param("eventId", eventId).param("attempt", attempt).param("delayMillis", delay.toMillis()).update();
    }

    public record PendingEvent(UUID eventId, UUID applicationId, String eventType, int schemaVersion, String payload,
                               int previousAttempts) {
        public int attempt() {
            return previousAttempts == Integer.MAX_VALUE ? previousAttempts : previousAttempts + 1;
        }
    }
}
