package investment.applications.controller.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import investment.applications.Applications.Currency;
import investment.applications.Applications.Decision;
import investment.applications.Applications.Details;
import investment.applications.Applications.ResolutionReason;
import investment.applications.Applications.Status;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ApplicationDetailsResponse(UUID id, String title, String description, BigDecimal amount, Currency currency,
                                         UUID categoryId, String categoryName, UUID costCenterId, String costCenterName,
                                         Status status, BigInteger requiredApprovals, long approvalCount, Instant createdAt,
                                         Instant reviewDeadline, int reviewPeriodDays, List<Decision> decisions,
                                         @JsonInclude(JsonInclude.Include.NON_NULL) ResolutionReason resolutionReason,
                                         @JsonInclude(JsonInclude.Include.NON_NULL) String resolutionMessage) {
    public static ApplicationDetailsResponse from(Details details) {
        var application = details.application();
        return new ApplicationDetailsResponse(application.id(), application.title(), details.description(),
                application.amount(), application.currency(), details.categoryId(), details.categoryName(),
                details.costCenterId(), details.costCenterName(), application.status(), application.requiredApprovals(),
                application.approvalCount(), application.createdAt(), application.reviewDeadline(),
                details.reviewPeriodDays(), details.decisions(), details.resolutionReason(),
                details.resolutionReason() == ResolutionReason.REVIEW_EXPIRED
                        ? "The review was not completed in time. You can submit a new application." : null);
    }
}
