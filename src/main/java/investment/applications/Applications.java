package investment.applications;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public interface Applications {
    Details submit(Actor actor, Submission submission);

    Page list(Actor actor, Query query, int page, int size);

    List<UUID> orderedIds(Actor actor, Query query);

    Optional<Details> find(Actor actor, UUID id);

    Optional<ReviewDetails> findReview(Actor actor, UUID id);

    DecisionResult recordDecision(Actor actor, UUID applicationId, Vote vote);

    enum Currency { EUR, USD }

    enum Status { PENDING, APPROVED, REJECTED }

    enum ReviewState { WAITING, APPROVED, REJECTED }

    enum Sort { SUBMITTED_ASC, SUBMITTED_DESC, DEADLINE_ASC, DEADLINE_DESC }

    record Query(Status status, ReviewState reviewState, Sort sort) {}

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
                   Instant createdAt, Instant reviewDeadline) {}

    record Details(Summary application, String description, UUID categoryId, String categoryName,
                   UUID costCenterId, String costCenterName, List<String> comments,
                   ResolutionReason resolutionReason, Instant finalizedAt) {
        public Details {
            comments = List.copyOf(comments);
        }
    }

    record ReviewDetails(UUID id, String title, BigDecimal amount, Currency currency, String description,
                         UUID categoryId, String categoryName, UUID costCenterId, String costCenterName,
                         Instant createdAt, Instant reviewDeadline, PersonalDecision decision) {}

    record PersonalDecision(Outcome outcome, String comment, Instant recordedAt) {
        public static PersonalDecision from(Decision decision) {
            return new PersonalDecision(decision.outcome(), decision.comment(), decision.recordedAt());
        }
    }

    record Vote(Outcome outcome, String comment) {}

    record Decision(UUID id, UUID approverId, Outcome outcome, String comment, Instant recordedAt) {}

    sealed interface DecisionResult permits RecordedDecision, DecisionFailure {}

    record RecordedDecision(PersonalDecision decision, boolean replay) implements DecisionResult {}

    enum DecisionFailure implements DecisionResult {
        APPLICATION_UNAVAILABLE, DECISION_ALREADY_RECORDED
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

    class AccessForbidden extends RuntimeException {}
}
