package investment.notifications.service;

import investment.notifications.Notifications;
import investment.notifications.persistence.NotificationInbox;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class NotificationService implements Notifications {
    private final NotificationInbox inbox;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(UUID recipientId, int page, int size) {
        long count = inbox.count(recipientId);
        return new Page(inbox.list(recipientId, size, (long) page * size), page, size, count, Math.ceilDiv(count, size),
                inbox.hasUnread(recipientId));
    }

    @Override
    @Transactional
    public boolean markRead(UUID recipientId, UUID notificationId) {
        return inbox.markRead(recipientId, notificationId);
    }
}
