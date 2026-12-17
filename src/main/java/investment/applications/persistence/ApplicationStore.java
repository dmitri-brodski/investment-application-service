package investment.applications.persistence;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.ApplicationFinalizedEvent;
import investment.applications.Applications.Actor;
import investment.applications.Applications.Decision;
import investment.applications.Applications.Outcome;
import investment.applications.Applications.Query;
import investment.applications.domain.InvestmentApplication;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class ApplicationStore {
    private final ApplicationRows rows;
    private final DecisionRows decisions;
    private final EntityManager entityManager;
    private final ObjectMapper json;

    public void insert(InvestmentApplication application, ApplicationAcceptedEvent event) {
        entityManager.persist(new ApplicationRow(application));
        entityManager.flush();
        insertEvent(event.eventId(), event.applicationId(), event.eventType(), event.schemaVersion(),
                event.occurredAt(), event);
    }

    public List<UUID> findDueReviewIds(Instant cutoff, int limit) {
        return rows.findDueReviewIds(cutoff, limit);
    }

    public Optional<InvestmentApplication> lock(UUID id) {
        var row = entityManager.find(ApplicationRow.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (row == null) {
            return Optional.empty();
        }
        // Refresh under the lock so a row already managed by an enclosing transaction is current.
        entityManager.refresh(row);
        return Optional.of(row.toDomain());
    }

    public Optional<Decision> findDecision(UUID id, UUID approverId) {
        return decisions.findByApplicationIdAndApproverId(id, approverId).map(DecisionRow::toDecision);
    }

    public List<String> decisionComments(UUID id) {
        return decisions.findComments(id).stream().filter(comment -> !comment.isBlank()).toList();
    }

    public long countApprovals(UUID id) {
        return decisions.countByApplicationIdAndOutcome(id, Outcome.APPROVE);
    }

    public void insertDecision(UUID applicationId, Decision decision) {
        entityManager.persist(new DecisionRow(applicationId, decision));
    }

    public void finalizeReview(ApplicationFinalizedEvent event) {
        entityManager.getReference(ApplicationRow.class, event.applicationId())
                .finalizeReview(event.status(), event.resolutionReason(), event.occurredAt());
        entityManager.flush();
        insertEvent(event.eventId(), event.applicationId(), event.eventType(), event.schemaVersion(),
                event.occurredAt(), event);
    }

    private void insertEvent(UUID eventId, UUID applicationId, String eventType, int schemaVersion,
                             Instant occurredAt, Object event) {
        entityManager.createNativeQuery("""
                INSERT INTO application_outbox (event_id, application_id, event_type, schema_version, occurred_at, payload)
                VALUES (:eventId, :applicationId, :eventType, :schemaVersion, :occurredAt, CAST(:payload AS jsonb))
                """)
                .setParameter("eventId", eventId)
                .setParameter("applicationId", applicationId)
                .setParameter("eventType", eventType)
                .setParameter("schemaVersion", schemaVersion)
                .setParameter("occurredAt", occurredAt)
                .setParameter("payload", json.writeValueAsString(event))
                .executeUpdate();
    }

    public Optional<InvestmentApplication> findOwned(UUID id, UUID requesterId) {
        return rows.findByIdAndRequesterId(id, requesterId).map(ApplicationRow::toDomain);
    }

    public Optional<InvestmentApplication> find(UUID id) {
        return rows.findById(id).map(ApplicationRow::toDomain);
    }

    public long count(Visibility visibility) {
        return rows.countVisible(visibility.requesterId(), visibility.approverId(),
                visibility.status(), visibility.reviewState());
    }

    public List<InvestmentApplication> list(Visibility visibility, int size, long offset) {
        return rows.findVisible(visibility.requesterId(), visibility.approverId(), visibility.status(),
                visibility.reviewState(), visibility.sort(), size, offset).stream().map(ApplicationRow::toDomain).toList();
    }

    public List<UUID> orderedIds(Visibility visibility) {
        return rows.findVisibleIds(visibility.requesterId(), visibility.approverId(), visibility.status(),
                visibility.reviewState(), visibility.sort());
    }

    public record Visibility(UUID requesterId, UUID approverId, String status, String reviewState, String sort) {
        public static Visibility forActor(Actor actor, Query query) {
            return switch (actor.role()) {
                case REQUESTER -> new Visibility(actor.id(), null,
                        query.status() == null ? null : query.status().name(), null, query.sort().name());
                case APPROVER -> new Visibility(null, actor.id(), null, query.reviewState().name(), query.sort().name());
            };
        }
    }
}
