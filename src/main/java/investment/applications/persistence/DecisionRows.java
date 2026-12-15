package investment.applications.persistence;

import investment.applications.Applications.Outcome;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface DecisionRows extends JpaRepository<DecisionRow, UUID> {
    Optional<DecisionRow> findByApplicationIdAndApproverId(UUID applicationId, UUID approverId);

    List<DecisionRow> findByApplicationIdOrderByRecordedAtAscIdAsc(UUID applicationId);

    long countByApplicationIdAndOutcome(UUID applicationId, Outcome outcome);

    @Query("""
            SELECT d.applicationId AS applicationId, count(d) AS approvalCount
            FROM DecisionRow d WHERE d.applicationId IN :applicationIds AND d.outcome = :outcome
            GROUP BY d.applicationId
            """)
    List<ApprovalCount> countByApplicationsAndOutcome(List<UUID> applicationIds, Outcome outcome);

    interface ApprovalCount {
        UUID getApplicationId();

        long getApprovalCount();
    }
}
