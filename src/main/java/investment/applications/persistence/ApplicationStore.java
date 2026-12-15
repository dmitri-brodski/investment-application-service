package investment.applications.persistence;

import investment.applications.ApplicationAcceptedEvent;
import investment.applications.Applications.Status;
import investment.applications.domain.InvestmentApplication;
import jakarta.persistence.EntityManager;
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
    private final EntityManager entityManager;
    private final ObjectMapper json;

    public void insert(InvestmentApplication application, ApplicationAcceptedEvent event) {
        entityManager.persist(new ApplicationRow(application));
        entityManager.flush();
        entityManager.createNativeQuery("""
                INSERT INTO application_outbox (event_id, application_id, event_type, schema_version, occurred_at, payload)
                VALUES (:eventId, :applicationId, :eventType, :schemaVersion, :occurredAt, CAST(:payload AS jsonb))
                """)
                .setParameter("eventId", event.eventId())
                .setParameter("applicationId", event.applicationId())
                .setParameter("eventType", event.eventType())
                .setParameter("schemaVersion", event.schemaVersion())
                .setParameter("occurredAt", event.occurredAt())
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
