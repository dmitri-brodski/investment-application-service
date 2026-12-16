package investment.notifications.persistence;

import investment.applications.Applications.ResolutionReason;
import investment.applications.Applications.Status;
import investment.notifications.Notifications.Item;
import investment.notifications.Notifications.Type;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class NotificationInbox {
    private final JdbcClient jdbc;

    public void insert(UUID eventId, UUID recipientId, Item item) {
        jdbc.sql("""
                INSERT INTO notification_inbox
                    (id, event_id, recipient_id, type, application_id, message, occurred_at, review_deadline,
                     status, resolution_reason)
                VALUES (:id, :eventId, :recipientId, :type, :applicationId, :message, :occurredAt, :reviewDeadline,
                        :status, :resolutionReason)
                ON CONFLICT (event_id, recipient_id) DO NOTHING
                """).param("id", item.id()).param("eventId", eventId).param("recipientId", recipientId)
                .param("type", item.type().name()).param("applicationId", item.applicationId())
                .param("message", item.message()).param("occurredAt", item.occurredAt().atOffset(ZoneOffset.UTC))
                .param("reviewDeadline", item.reviewDeadline() == null ? null : item.reviewDeadline().atOffset(ZoneOffset.UTC))
                .param("status", item.status() == null ? null : item.status().name())
                .param("resolutionReason", item.resolutionReason() == null ? null : item.resolutionReason().name())
                .update();
    }

    public List<Item> list(UUID recipientId, int size, long offset) {
        return jdbc.sql("""
                SELECT id, type, application_id, message, occurred_at, read_at, review_deadline, status, resolution_reason
                FROM notification_inbox
                WHERE recipient_id = :recipientId
                ORDER BY occurred_at DESC, id
                LIMIT :size OFFSET :offset
                """).param("recipientId", recipientId).param("size", size).param("offset", offset)
                .query((row, index) -> new Item(row.getObject("id", UUID.class), Type.valueOf(row.getString("type")),
                        row.getObject("application_id", UUID.class), row.getString("message"),
                        instant(row.getObject("occurred_at", OffsetDateTime.class)),
                        instant(row.getObject("read_at", OffsetDateTime.class)),
                        instant(row.getObject("review_deadline", OffsetDateTime.class)),
                        enumValue(Status.class, row.getString("status")),
                        enumValue(ResolutionReason.class, row.getString("resolution_reason"))))
                .list();
    }

    public long count(UUID recipientId) {
        return jdbc.sql("SELECT count(*) FROM notification_inbox WHERE recipient_id = :recipientId")
                .param("recipientId", recipientId).query(Long.class).single();
    }

    public boolean hasUnread(UUID recipientId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM notification_inbox WHERE recipient_id = :recipientId AND read_at IS NULL
                )
                """).param("recipientId", recipientId).query(Boolean.class).single();
    }

    public boolean markRead(UUID recipientId, UUID notificationId) {
        return jdbc.sql("""
                UPDATE notification_inbox SET read_at = COALESCE(read_at, clock_timestamp())
                WHERE recipient_id = :recipientId AND id = :id
                """).param("recipientId", recipientId).param("id", notificationId).update() == 1;
    }

    private static Instant instant(OffsetDateTime date) {
        return date == null ? null : date.toInstant();
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }
}
