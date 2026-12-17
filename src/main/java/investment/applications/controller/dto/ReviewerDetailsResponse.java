package investment.applications.controller.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import investment.applications.Applications.Currency;
import investment.applications.Applications.ReviewDetails;
import java.time.Instant;
import java.util.UUID;

public record ReviewerDetailsResponse(UUID id, String title, String description, String amount, Currency currency,
                                       UUID categoryId, String categoryName, UUID costCenterId, String costCenterName,
                                       Instant createdAt, Instant reviewDeadline, boolean canDecide,
                                       @JsonInclude(JsonInclude.Include.NON_NULL) DecisionResponse decision) {
    public static ReviewerDetailsResponse from(ReviewDetails details) {
        return new ReviewerDetailsResponse(details.id(), details.title(), details.description(),
                details.amount().toPlainString(), details.currency(), details.categoryId(), details.categoryName(),
                details.costCenterId(), details.costCenterName(), details.createdAt(), details.reviewDeadline(),
                details.decision() == null, details.decision() == null ? null : DecisionResponse.from(details.decision()));
    }
}
