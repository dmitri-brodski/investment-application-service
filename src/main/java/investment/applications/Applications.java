package investment.applications;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public interface Applications {
    Details submit(Actor actor, Submission submission);

    Page list(Actor actor, Status status, int page, int size);

    Optional<Details> find(Actor actor, UUID id);

    DecisionResult recordDecision(Actor actor, UUID applicationId, Vote vote);

    enum Currency { EUR, USD }

    enum Status { PENDING, APPROVED, REJECTED }

    enum Outcome { APPROVE, REJECT }

    enum ResolutionReason { REVIEW_EXPIRED }

    enum Role { REQUESTER, APPROVER }

    record Actor(UUID id, Role role) {
        public Actor {
            Objects.requireNonNull(id, "Actor ID is required");
            Objects.requireNonNull(role, "Actor role is required");
        }
    }

    record Submission(String title, String description, BigDecimal amount, Currency currency,
                      UUID categoryId, UUID costCenterId) {}

    record Summary(UUID id, String title, BigDecimal amount, Currency currency, Status status,
                   BigInteger requiredApprovals, long approvalCount, Instant createdAt, Instant reviewDeadline) {}

    record Details(Summary application, String description, UUID categoryId, String categoryName,
                   UUID costCenterId, String costCenterName, int reviewPeriodDays, List<Decision> decisions,
                   ResolutionReason resolutionReason) {
        public Details {
            decisions = List.copyOf(decisions);
        }
    }

    record Vote(Outcome outcome, String comment) {}

    record Decision(UUID id, UUID approverId, Outcome outcome, String comment, Instant recordedAt) {}

    sealed interface DecisionResult permits RecordedDecision, DecisionFailure {}

    record RecordedDecision(Decision decision, Status applicationStatus, boolean replay) implements DecisionResult {}

    enum DecisionFailure implements DecisionResult {
        APPLICATION_NOT_FOUND, DECISION_ALREADY_RECORDED, APPLICATION_ALREADY_FINAL
    }

    record Page(List<Summary> items, int page, int size, long totalElements, long totalPages) {
        public Page {
            items = List.copyOf(items);
        }
    }

    class InvalidInput extends RuntimeException {
        private final Map<String, String> fields;

        public InvalidInput(Map<String, String> fields) {
            super("Application validation failed");
            this.fields = Map.copyOf(fields);
        }

        public Map<String, String> fields() {
            return fields;
        }
    }

    class SubmissionForbidden extends RuntimeException {}

    class DecisionForbidden extends RuntimeException {}
}
