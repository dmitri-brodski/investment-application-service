package investment.applications.persistence;

import investment.applications.Applications.Decision;
import investment.applications.Applications.Outcome;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "application_decisions")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class DecisionRow {
    @Id
    private UUID id;
    private UUID applicationId;
    private UUID approverId;

    @Enumerated(EnumType.STRING)
    private Outcome outcome;

    private String comment;
    private Instant recordedAt;

    DecisionRow(UUID applicationId, Decision decision) {
        id = decision.id();
        this.applicationId = applicationId;
        approverId = decision.approverId();
        outcome = decision.outcome();
        comment = decision.comment();
        recordedAt = decision.recordedAt();
    }

    Decision toDecision() {
        return new Decision(id, approverId, outcome, comment, recordedAt);
    }
}
