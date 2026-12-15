package investment.notifications.service;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.ApplicationFinalizedEvent;
import investment.applications.ApplicationLifecycleEvent;
import investment.applications.Applications.ResolutionReason;
import investment.messaging.EventEnvelope;
import investment.messaging.MessageSubscription;
import investment.notifications.Notifications.Item;
import investment.notifications.Notifications.Type;
import investment.notifications.persistence.NotificationInbox;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ApplicationLifecycleSubscription implements MessageSubscription {
    private final NotificationInbox inbox;

    @Override
    public String topic() {
        return ApplicationLifecycleEvent.TOPIC;
    }

    @Override
    public String name() {
        return "notifications.application-lifecycle";
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void consume(EventEnvelope event) {
        switch (event) {
            case ApplicationAcceptedEvent accepted when accepted.schemaVersion() == ApplicationAcceptedEvent.SCHEMA_VERSION ->
                    deliverAcceptance(accepted);
            case ApplicationFinalizedEvent finalized when finalized.schemaVersion() == ApplicationFinalizedEvent.SCHEMA_VERSION ->
                    deliverFinalization(finalized);
            default -> throw new IllegalArgumentException("Unsupported application lifecycle event");
        }
    }

    private void deliverAcceptance(ApplicationAcceptedEvent event) {
        var confirmation = new Item(UUID.randomUUID(), Type.APPLICATION_ACCEPTED, event.applicationId(),
                "Your application has been accepted and will be reviewed within " + event.reviewPeriodDays() + " days.",
                event.occurredAt(), null, event.reviewDeadline(), null, null);
        inbox.insert(event.eventId(), event.requesterId(), confirmation);
        for (var approverId : event.approverIds()) {
            var request = new Item(UUID.randomUUID(), Type.APPLICATION_REVIEW_REQUESTED, event.applicationId(),
                    "A new application is available for review.", event.occurredAt(), null, event.reviewDeadline(),
                    null, null);
            inbox.insert(event.eventId(), approverId, request);
        }
    }

    private void deliverFinalization(ApplicationFinalizedEvent event) {
        String message = event.resolutionReason() == ResolutionReason.REVIEW_EXPIRED
                ? "The review was not completed in time. You can submit a new application."
                : switch (event.status()) {
                    case APPROVED -> "Your application has been approved.";
                    case REJECTED -> "Your application has been rejected.";
                    case PENDING -> throw new IllegalArgumentException("A finalized application must be closed");
                };
        var outcome = new Item(UUID.randomUUID(), Type.APPLICATION_FINALIZED, event.applicationId(), message,
                event.occurredAt(), null, null, event.status(), event.resolutionReason());
        inbox.insert(event.eventId(), event.requesterId(), outcome);
    }
}
