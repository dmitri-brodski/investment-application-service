package investment.applications.persistence;

import investment.applications.Applications.Outcome;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface DecisionRows extends JpaRepository<DecisionRow, UUID> {
    Optional<DecisionRow> findByApplicationIdAndApproverId(UUID applicationId, UUID approverId);

    @Query("""
            SELECT d.comment FROM DecisionRow d
            WHERE d.applicationId = :applicationId AND d.comment IS NOT NULL
            ORDER BY d.recordedAt ASC, d.id ASC
            """)
    List<String> findComments(UUID applicationId);

    long countByApplicationIdAndOutcome(UUID applicationId, Outcome outcome);
}
