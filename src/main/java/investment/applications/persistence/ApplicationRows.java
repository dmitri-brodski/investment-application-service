package investment.applications.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ApplicationRows extends JpaRepository<ApplicationRow, UUID> {
    String VISIBLE_FILTER = """
            WHERE (CAST(:requesterId AS uuid) IS NULL OR requester_id = :requesterId)
              AND (CAST(:status AS text) IS NULL OR status = :status)
            """;

    Optional<ApplicationRow> findByIdAndRequesterId(UUID id, UUID requesterId);

    @Query(value = """
            SELECT id FROM applications
            WHERE status = 'PENDING' AND review_deadline <= :cutoff
            ORDER BY review_deadline, id
            LIMIT :limit
            """, nativeQuery = true)
    List<UUID> findDueReviewIds(Instant cutoff, int limit);

    @Query(value = "SELECT count(*) FROM applications " + VISIBLE_FILTER, nativeQuery = true)
    long countVisible(UUID requesterId, String status);

    @Query(value = "SELECT * FROM applications " + VISIBLE_FILTER + """
            ORDER BY created_at DESC, id ASC
            LIMIT :size OFFSET :offset
            """, nativeQuery = true)
    List<ApplicationRow> findVisible(UUID requesterId, String status, int size, long offset);
}
