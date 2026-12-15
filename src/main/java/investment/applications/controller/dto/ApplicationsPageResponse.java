package investment.applications.controller.dto;

import investment.applications.Applications.Currency;
import investment.applications.Applications.Page;
import investment.applications.Applications.Status;
import investment.applications.Applications.Summary;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ApplicationsPageResponse(List<Item> items, int page, int size, long totalElements, long totalPages) {
    public static ApplicationsPageResponse from(Page result) {
        return new ApplicationsPageResponse(result.items().stream().map(Item::from).toList(), result.page(),
                result.size(), result.totalElements(), result.totalPages());
    }

    public record Item(UUID id, String title, BigDecimal amount, Currency currency, Status status,
                       BigInteger requiredApprovals, long approvalCount, Instant createdAt, Instant reviewDeadline) {
        private static Item from(Summary summary) {
            return new Item(summary.id(), summary.title(), summary.amount(), summary.currency(), summary.status(),
                    summary.requiredApprovals(), summary.approvalCount(), summary.createdAt(), summary.reviewDeadline());
        }
    }
}
