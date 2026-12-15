package investment.applications.persistence;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ApplicationExpiryLease {
    private static final int LEASE_SECONDS = 120;

    private final JdbcTemplate jdbc;

    public boolean tryAcquire(UUID owner) {
        return jdbc.update("""
                UPDATE application_expiry_lease
                SET owner_token = ?, expires_at = clock_timestamp() + (? * INTERVAL '1 second')
                WHERE id = (
                    SELECT id FROM application_expiry_lease
                    WHERE id = 1 AND (owner_token IS NULL OR expires_at <= clock_timestamp())
                    FOR UPDATE SKIP LOCKED
                )
                """, owner, LEASE_SECONDS) == 1;
    }

    // Keep this row locked until the application transaction commits or rolls back.
    public boolean lockIfCurrent(UUID owner) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT FROM (
                        SELECT expires_at FROM application_expiry_lease
                        WHERE id = 1 AND owner_token = ?
                        FOR UPDATE SKIP LOCKED
                    ) lease WHERE expires_at > clock_timestamp()
                )
                """, Boolean.class, owner));
    }

    // Call while holding the row lock acquired by lockIfCurrent in the same transaction.
    public void renew(UUID owner) {
        jdbc.update("""
                UPDATE application_expiry_lease
                SET expires_at = clock_timestamp() + (? * INTERVAL '1 second')
                WHERE id = 1 AND owner_token = ?
                """, LEASE_SECONDS, owner);
    }

    public void release(UUID owner) {
        jdbc.update("""
                UPDATE application_expiry_lease SET owner_token = NULL, expires_at = NULL
                WHERE id = 1 AND owner_token = ?
                """, owner);
    }
}
