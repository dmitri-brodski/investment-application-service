package investment.applications.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ApplicationRows extends JpaRepository<ApplicationRow, UUID> {
    String VISIBLE_FILTER = """
            FROM applications a
            LEFT JOIN application_decisions d ON d.application_id = a.id AND d.approver_id = :approverId
            WHERE (CAST(:requesterId AS uuid) IS NULL OR a.requester_id = :requesterId)
              AND (CAST(:status AS text) IS NULL OR a.status = :status)
              AND CASE CAST(:reviewState AS text)
                    WHEN 'WAITING' THEN a.status = 'PENDING' AND d.id IS NULL
                    WHEN 'APPROVED' THEN d.outcome = 'APPROVE'
                    WHEN 'REJECTED' THEN d.outcome = 'REJECT'
                    ELSE CAST(:reviewState AS text) IS NULL
                  END
            """;

    String VISIBLE_ORDER = """
            ORDER BY CASE WHEN :sort = 'SUBMITTED_ASC' THEN a.created_at END ASC,
                     CASE WHEN :sort = 'SUBMITTED_DESC' THEN a.created_at END DESC,
                     CASE WHEN :sort = 'DEADLINE_ASC' THEN a.review_deadline END ASC,
                     CASE WHEN :sort = 'DEADLINE_DESC' THEN a.review_deadline END DESC,
                     a.id ASC
            """;

    Optional<ApplicationRow> findByIdAndRequesterId(UUID id, UUID requesterId);

    @Query(value = """
            SELECT id FROM applications
            WHERE status = 'PENDING' AND review_deadline <= :cutoff
            ORDER BY review_deadline, id
            LIMIT :limit
            """, nativeQuery = true)
    List<UUID> findDueReviewIds(Instant cutoff, int limit);

    @Query(value = "SELECT count(*) " + VISIBLE_FILTER, nativeQuery = true)
    long countVisible(UUID requesterId, UUID approverId, String status, String reviewState);

    @Query(value = "SELECT a.* " + VISIBLE_FILTER + VISIBLE_ORDER + "LIMIT :size OFFSET :offset", nativeQuery = true)
    List<ApplicationRow> findVisible(UUID requesterId, UUID approverId, String status, String reviewState,
                                     String sort, int size, long offset);

    @Query(value = "SELECT a.id " + VISIBLE_FILTER + VISIBLE_ORDER, nativeQuery = true)
    List<UUID> findVisibleIds(UUID requesterId, UUID approverId, String status, String reviewState, String sort);
}
