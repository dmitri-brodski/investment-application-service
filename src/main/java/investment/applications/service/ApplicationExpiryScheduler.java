package investment.applications.service;

import investment.applications.Applications.ResolutionReason;
import investment.applications.persistence.ApplicationExpiryLease;
import investment.applications.persistence.ApplicationStore;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@EnableScheduling
@Slf4j
class ApplicationExpiryScheduler {
    private static final int SCAN_LIMIT = 100;
    private static final String SCAN_DELAY = "${investment.applications.expiry.scan-delay:5m}";

    private final ApplicationStore applications;
    private final ApplicationService applicationService;
    private final ApplicationExpiryLease lease;
    private final InstantSource clock;
    private final TransactionTemplate itemTransaction;

    ApplicationExpiryScheduler(ApplicationStore applications, ApplicationService applicationService,
                               ApplicationExpiryLease lease, InstantSource clock,
                               PlatformTransactionManager transactions) {
        this.applications = applications;
        this.applicationService = applicationService;
        this.lease = lease;
        this.clock = clock;
        this.itemTransaction = new TransactionTemplate(transactions);
        itemTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        itemTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Scheduled(initialDelayString = SCAN_DELAY, fixedDelayString = SCAN_DELAY)
    void closeDueReviews() {
        UUID owner = UUID.randomUUID();
        if (!lease.tryAcquire(owner)) {
            return;
        }
        try {
            var cutoff = clock.instant().truncatedTo(ChronoUnit.MICROS);
            for (var applicationId : applications.findDueReviewIds(cutoff, SCAN_LIMIT)) {
                try {
                    var result = processReview(applicationId, owner);
                    if (result == ProcessingResult.STALE_OWNER) {
                        return;
                    }
                    if (result == ProcessingResult.EXPIRED) {
                        log.info("Expired review for application {} with reason {}", applicationId,
                                ResolutionReason.REVIEW_EXPIRED);
                    }
                } catch (RuntimeException failure) {
                    log.warn("Could not expire review for application {}", applicationId, failure);
                }
            }
        } finally {
            lease.release(owner);
        }
    }

    private ProcessingResult processReview(UUID applicationId, UUID owner) {
        return itemTransaction.execute(transaction -> {
            if (!lease.lockIfCurrent(owner)) {
                return ProcessingResult.STALE_OWNER;
            }
            boolean expired = applicationService.expireReview(applicationId);
            lease.renew(owner);
            return expired ? ProcessingResult.EXPIRED : ProcessingResult.UNCHANGED;
        });
    }

    private enum ProcessingResult {
        STALE_OWNER, UNCHANGED, EXPIRED
    }
}
