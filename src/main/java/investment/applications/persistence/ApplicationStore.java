package investment.applications.persistence;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.ApplicationFinalizedEvent;
import investment.applications.Applications.Decision;
import investment.applications.Applications.Outcome;
import investment.applications.Applications.Status;
import investment.applications.domain.InvestmentApplication;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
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

    public List<Decision> decisionHistory(UUID id) {
        return decisions.findByApplicationIdOrderByRecordedAtAscIdAsc(id).stream().map(DecisionRow::toDecision).toList();
    }

    public long countApprovals(UUID id) {
        return decisions.countByApplicationIdAndOutcome(id, Outcome.APPROVE);
    }

    public Map<UUID, Long> countApprovals(List<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return decisions.countByApplicationsAndOutcome(ids, Outcome.APPROVE).stream().collect(Collectors.toMap(
                DecisionRows.ApprovalCount::getApplicationId, DecisionRows.ApprovalCount::getApprovalCount));
    }

    public void insertDecision(UUID applicationId, Decision decision) {
        entityManager.persist(new DecisionRow(applicationId, decision));
    }

    public void finalizeReview(ApplicationFinalizedEvent event) {
        entityManager.getReference(ApplicationRow.class, event.applicationId())
                .finalizeReview(event.status(), event.resolutionReason());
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

    public Optional<InvestmentApplication> find(UUID id, UUID requesterId) {
        var row = requesterId == null ? rows.findById(id) : rows.findByIdAndRequesterId(id, requesterId);
        return row.map(ApplicationRow::toDomain);
    }

    public long count(UUID requesterId, Status status) {
        return rows.countVisible(requesterId, status == null ? null : status.name());
    }

    public List<InvestmentApplication> list(UUID requesterId, Status status, int size, long offset) {
        return rows.findVisible(requesterId, status == null ? null : status.name(), size, offset).stream()
                .map(ApplicationRow::toDomain)
                .toList();
    }
}
