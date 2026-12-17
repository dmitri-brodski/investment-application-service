package investment.applications.controller.dto;

import investment.applications.Applications.Currency;
import investment.applications.Applications.Page;
import investment.applications.Applications.Status;
import investment.applications.Applications.Summary;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ApplicationsPageResponse {
    private ApplicationsPageResponse() {}

    public record ApplicantPageResponse(List<ApplicantItem> items, int page, int size,
                                        long totalElements, long totalPages) {
        public static ApplicantPageResponse from(Page result) {
            return new ApplicantPageResponse(result.items().stream().map(ApplicantItem::from).toList(), result.page(),
                    result.size(), result.totalElements(), result.totalPages());
        }
    }

    public record ReviewerPageResponse(List<ReviewerItem> items, int page, int size,
                                        long totalElements, long totalPages) {
        public static ReviewerPageResponse from(Page result) {
            return new ReviewerPageResponse(result.items().stream().map(ReviewerItem::from).toList(), result.page(),
                    result.size(), result.totalElements(), result.totalPages());
        }
    }

    public record ApplicantItem(UUID id, String title, String amount, Currency currency, Status status,
                                Instant createdAt) {
        private static ApplicantItem from(Summary item) {
            return new ApplicantItem(item.id(), item.title(), item.amount().toPlainString(),
                    item.currency(), item.status(), item.createdAt());
        }
    }

    public record ReviewerItem(UUID id, String title, String amount, Currency currency,
                                Instant createdAt, Instant reviewDeadline) {
        private static ReviewerItem from(Summary item) {
            return new ReviewerItem(item.id(), item.title(), item.amount().toPlainString(),
                    item.currency(), item.createdAt(), item.reviewDeadline());
        }
    }
}
