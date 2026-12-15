package investment.applications;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record ApplicationAcceptedEvent(
        UUID eventId, String eventType, int schemaVersion, UUID applicationId, UUID requesterId, Instant occurredAt,
        int reviewPeriodDays, Instant reviewDeadline, List<UUID> approverIds) implements ApplicationLifecycleEvent {
    public static final String TYPE = "APPLICATION_ACCEPTED";
    public static final int SCHEMA_VERSION = 1;

    public ApplicationAcceptedEvent {
        approverIds = List.copyOf(approverIds);
    }

    public static ApplicationAcceptedEvent of(
            UUID applicationId, UUID requesterId, Instant occurredAt, int reviewPeriodDays, Instant reviewDeadline,
            Set<UUID> approverIds) {
        return new ApplicationAcceptedEvent(UUID.randomUUID(), TYPE, SCHEMA_VERSION, applicationId, requesterId,
                occurredAt, reviewPeriodDays, reviewDeadline, approverIds.stream().sorted().toList());
    }
}
