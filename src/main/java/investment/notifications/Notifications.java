package investment.notifications;

import investment.applications.Applications.ResolutionReason;
import investment.applications.Applications.Status;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface Notifications {
    Page list(UUID recipientId, int page, int size);

    boolean markRead(UUID recipientId, UUID notificationId);

    enum Type { APPLICATION_ACCEPTED, APPLICATION_REVIEW_REQUESTED, APPLICATION_FINALIZED }

    record Item(UUID id, Type type, UUID applicationId, String message, Instant occurredAt, Instant readAt,
                Instant reviewDeadline, Status status, ResolutionReason resolutionReason) {}

    record Page(List<Item> items, int page, int size, long totalElements, long totalPages, boolean hasUnread) {
        public Page {
            items = List.copyOf(items);
        }
    }
}
