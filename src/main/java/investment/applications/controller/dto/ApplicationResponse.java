package investment.applications.controller.dto;

import investment.applications.Applications.Currency;
import investment.applications.Applications.Details;
import investment.applications.Applications.Status;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.UUID;

public record ApplicationResponse(UUID id, String title, String description, BigDecimal amount, Currency currency,
                                  UUID categoryId, UUID costCenterId, Status status, BigInteger requiredApprovals,
                                  long approvalCount, Instant createdAt, Instant reviewDeadline, int reviewPeriodDays) {
    public static ApplicationResponse from(Details details) {
        var application = details.application();
        return new ApplicationResponse(application.id(), application.title(), details.description(), application.amount(),
                application.currency(), details.categoryId(), details.costCenterId(), application.status(),
                application.requiredApprovals(), application.approvalCount(), application.createdAt(),
                application.reviewDeadline(), details.reviewPeriodDays());
    }
}
