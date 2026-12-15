package investment.messaging;

import java.time.Instant;
import java.util.UUID;

/** Metadata carried by a versioned integration event together with its typed payload. */
public interface EventEnvelope {
    UUID eventId();

    String eventType();

    int schemaVersion();

    Instant occurredAt();

    UUID routingKey();
}
