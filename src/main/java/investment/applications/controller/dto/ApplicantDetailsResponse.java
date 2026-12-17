package investment.applications.controller.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import investment.applications.Applications.Currency;
import investment.applications.Applications.Details;
import investment.applications.Applications.ResolutionReason;
import investment.applications.Applications.Status;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ApplicantDetailsResponse(UUID id, String title, String description, String amount, Currency currency,
                                       UUID categoryId, String categoryName, UUID costCenterId, String costCenterName,
                                       Status status, Instant createdAt, Instant reviewDeadline,
                                       @Schema(types = {"string", "null"}, format = "date-time") Instant finalizedAt,
                                       List<String> comments,
                                       @JsonInclude(JsonInclude.Include.NON_NULL) ResolutionReason resolutionReason,
                                       @JsonInclude(JsonInclude.Include.NON_NULL) String resolutionMessage) {
    public static ApplicantDetailsResponse from(Details details) {
        var application = details.application();
        return new ApplicantDetailsResponse(application.id(), application.title(), details.description(),
                application.amount().toPlainString(), application.currency(), details.categoryId(),
                details.categoryName(), details.costCenterId(), details.costCenterName(), application.status(),
                application.createdAt(), application.reviewDeadline(), details.finalizedAt(), details.comments(),
                details.resolutionReason(), details.resolutionReason() == ResolutionReason.REVIEW_EXPIRED
                        ? "The review was not completed in time. You can submit a new application." : null);
    }
}
