package investment.applications.persistence;

import investment.applications.Applications.Currency;
import investment.applications.Applications.ResolutionReason;
import investment.applications.Applications.Status;
import investment.applications.domain.InvestmentApplication;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "applications")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ApplicationRow {
    @Id
    private UUID id;
    private UUID requesterId;
    private String title;
    private String description;

    @Column(columnDefinition = "numeric")
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    private Currency currency;

    private UUID categoryId;
    private UUID costCenterId;

    @Column(precision = 5, scale = 4)
    private BigDecimal appliedRate;

    @Column(columnDefinition = "numeric")
    private BigInteger requiredApprovals;

    @Enumerated(EnumType.STRING)
    private Status status;

    @Enumerated(EnumType.STRING)
    private ResolutionReason resolutionReason;

    private Instant createdAt;
    private Instant reviewDeadline;
    private Instant finalizedAt;

    ApplicationRow(InvestmentApplication application) {
        id = application.id();
        requesterId = application.requesterId();
        title = application.title();
        description = application.description();
        amount = application.amount();
        currency = application.currency();
        categoryId = application.categoryId();
        costCenterId = application.costCenterId();
        appliedRate = application.appliedRate();
        requiredApprovals = application.requiredApprovals();
        status = application.status();
        resolutionReason = application.resolutionReason();
        createdAt = application.createdAt();
        reviewDeadline = application.reviewDeadline();
        finalizedAt = application.finalizedAt();
    }

    void finalizeReview(Status finalStatus, ResolutionReason reason, Instant finalizedAt) {
        status = finalStatus;
        resolutionReason = reason;
        this.finalizedAt = finalizedAt;
    }

    InvestmentApplication toDomain() {
        return new InvestmentApplication(id, requesterId, title, description, amount, currency, categoryId,
                costCenterId, appliedRate, requiredApprovals, status, createdAt, reviewDeadline, finalizedAt,
                resolutionReason);
    }
}
