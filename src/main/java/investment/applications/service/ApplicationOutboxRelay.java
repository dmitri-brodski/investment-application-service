package investment.applications.service;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.ApplicationFinalizedEvent;
import investment.applications.ApplicationLifecycleEvent;
import investment.applications.persistence.ApplicationOutbox;
import investment.applications.persistence.ApplicationOutbox.PendingEvent;
import investment.messaging.MessagePublisher;
import investment.messaging.RetryBackoff;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
@Slf4j
class ApplicationOutboxRelay {
    private static final String SCAN_DELAY = "${investment.applications.outbox.scan-delay:250ms}";
    private static final int SCAN_LIMIT = 100;

    private final ApplicationOutbox outbox;
    private final MessagePublisher publisher;
    private final ObjectMapper json;
    private final RetryBackoff backoff;
    private final TransactionTemplate itemTransaction;

    ApplicationOutboxRelay(ApplicationOutbox outbox, MessagePublisher publisher, ObjectMapper json,
            PlatformTransactionManager transactions,
            @Value("${investment.applications.outbox.retry-initial-delay:1s}") Duration retryInitial,
            @Value("${investment.applications.outbox.retry-max-delay:30s}") Duration retryMaximum) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.json = json;
        this.backoff = new RetryBackoff(retryInitial, retryMaximum);
        this.itemTransaction = new TransactionTemplate(transactions);
        itemTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        itemTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Scheduled(initialDelayString = SCAN_DELAY, fixedDelayString = SCAN_DELAY)
    void publishPendingEvents() {
        try {
            for (int processed = 0; processed < SCAN_LIMIT; processed++) {
                if (!Boolean.TRUE.equals(itemTransaction.execute(transaction ->
                        outbox.lockNext().map(this::publish).orElse(false)))) {
                    break;
                }
            }
        } catch (RuntimeException failure) {
            log.atWarn().addKeyValue("operation", "publish_scan")
                    .addKeyValue("failureType", failure.getClass().getSimpleName()).log("Outbox scan failed");
        }
    }

    private boolean publish(PendingEvent row) {
        int attempt = row.attempt();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    log.atWarn().addKeyValue("operation", "publish").addKeyValue("eventId", row.eventId())
                            .addKeyValue("attempt", attempt).log("Outbox transaction did not commit");
                }
            }
        });
        if (attempt > 1) {
            log.atInfo().addKeyValue("operation", "publish").addKeyValue("eventId", row.eventId())
                    .addKeyValue("attempt", attempt).log("Retrying outbox publication");
        }
        try {
            publisher.publish(ApplicationLifecycleEvent.TOPIC, deserialize(row));
        } catch (RuntimeException failure) {
            var delay = backoff.afterFailure(attempt);
            outbox.scheduleRetry(row.eventId(), attempt, delay);
            log.atWarn().addKeyValue("operation", "publish").addKeyValue("eventId", row.eventId())
                    .addKeyValue("attempt", attempt).addKeyValue("retryInMillis", delay.toMillis())
                    .addKeyValue("failureType", failure.getClass().getSimpleName()).log("Outbox publication failed");
            return true;
        }
        outbox.markPublished(row.eventId(), attempt);
        return true;
    }

    private ApplicationLifecycleEvent deserialize(PendingEvent row) {
        ApplicationLifecycleEvent event = switch (row.eventType()) {
            case ApplicationAcceptedEvent.TYPE -> {
                requireVersion(row.schemaVersion(), ApplicationAcceptedEvent.SCHEMA_VERSION);
                yield json.readValue(row.payload(), ApplicationAcceptedEvent.class);
            }
            case ApplicationFinalizedEvent.TYPE -> {
                requireVersion(row.schemaVersion(), ApplicationFinalizedEvent.SCHEMA_VERSION);
                yield json.readValue(row.payload(), ApplicationFinalizedEvent.class);
            }
            default -> throw new IllegalArgumentException("Unrecognized outbox event type");
        };
        if (!row.eventId().equals(event.eventId()) || !row.applicationId().equals(event.routingKey())
                || !row.eventType().equals(event.eventType()) || row.schemaVersion() != event.schemaVersion()
                || event.occurredAt() == null) {
            throw new IllegalArgumentException("Outbox event metadata is inconsistent");
        }
        return event;
    }

    private static void requireVersion(int storedVersion, int supportedVersion) {
        if (storedVersion != supportedVersion) {
            throw new IllegalArgumentException("Unsupported outbox event schema version");
        }
    }
}
