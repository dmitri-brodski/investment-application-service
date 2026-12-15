package investment.applications;

import com.fasterxml.jackson.annotation.JsonInclude;
import investment.applications.Applications.ResolutionReason;
import investment.applications.Applications.Status;
import java.time.Instant;
import java.util.UUID;

public record ApplicationFinalizedEvent(
        UUID eventId, String eventType, int schemaVersion, UUID applicationId, UUID requesterId, Instant occurredAt,
        Status status, @JsonInclude(JsonInclude.Include.NON_NULL) ResolutionReason resolutionReason) implements ApplicationLifecycleEvent {
    public static final String TYPE = "APPLICATION_FINALIZED";
    public static final int SCHEMA_VERSION = 1;

    public static ApplicationFinalizedEvent of(UUID applicationId, UUID requesterId, Instant occurredAt, Status status,
                                               ResolutionReason resolutionReason) {
        return new ApplicationFinalizedEvent(UUID.randomUUID(), TYPE, SCHEMA_VERSION, applicationId, requesterId,
                occurredAt, status, resolutionReason);
    }
}
