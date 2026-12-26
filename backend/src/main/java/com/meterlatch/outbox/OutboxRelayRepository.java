package com.meterlatch.outbox;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class OutboxRelayRepository {

    private final JdbcClient jdbcClient;

    public OutboxRelayRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<ClaimedOutboxRecord> claimBatch(int batchSize, Instant now, Instant leaseExpiresAt) {
        UUID leaseToken = UUID.randomUUID();
        return jdbcClient.sql("""
                        WITH claimed AS (
                            SELECT id
                            FROM admission.outbox
                            WHERE (
                                    state = 'PENDING' AND next_attempt_at <= :now
                                  )
                               OR (
                                    state = 'LEASED' AND lease_expires_at <= :now
                                  )
                            ORDER BY created_at
                            FOR UPDATE SKIP LOCKED
                            LIMIT :batchSize
                        )
                        UPDATE admission.outbox o
                        SET state = 'LEASED',
                            lease_token = :leaseToken,
                            lease_expires_at = :leaseExpiresAt,
                            attempts = attempts + 1
                        FROM claimed
                        WHERE o.id = claimed.id
                        RETURNING o.id, o.event_id, o.tenant_id, o.topic, o.partition_key,
                                  o.payload::text AS payload, o.attempts, o.lease_token
                        """)
                .param("now", Timestamp.from(now))
                .param("batchSize", batchSize)
                .param("leaseToken", leaseToken)
                .param("leaseExpiresAt", Timestamp.from(leaseExpiresAt))
                .query((rs, rowNum) -> new ClaimedOutboxRecord(
                        rs.getObject("id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("topic"),
                        rs.getString("partition_key"),
                        rs.getString("payload"),
                        rs.getInt("attempts"),
                        rs.getObject("lease_token", UUID.class)
                ))
                .list();
    }

    public boolean markPublished(UUID id, UUID leaseToken, Instant publishedAt) {
        int updated = jdbcClient.sql("""
                        UPDATE admission.outbox
                        SET state = 'PUBLISHED',
                            published_at = :publishedAt,
                            lease_token = NULL,
                            lease_expires_at = NULL,
                            error_summary = NULL
                        WHERE id = :id
                          AND lease_token = :leaseToken
                          AND state = 'LEASED'
                        """)
                .param("publishedAt", Timestamp.from(publishedAt))
                .param("id", id)
                .param("leaseToken", leaseToken)
                .update();
        return updated == 1;
    }

    public void reschedule(UUID id, UUID leaseToken, Instant nextAttemptAt, String errorSummary) {
        jdbcClient.sql("""
                        UPDATE admission.outbox
                        SET state = 'PENDING',
                            next_attempt_at = :nextAttemptAt,
                            lease_token = NULL,
                            lease_expires_at = NULL,
                            error_summary = :errorSummary
                        WHERE id = :id
                          AND lease_token = :leaseToken
                          AND state = 'LEASED'
                        """)
                .param("nextAttemptAt", Timestamp.from(nextAttemptAt))
                .param("errorSummary", errorSummary)
                .param("id", id)
                .param("leaseToken", leaseToken)
                .update();
    }

    public boolean hasActivePublication(UUID eventId) {
        Integer count = jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM admission.outbox
                        WHERE event_id = :eventId
                          AND state IN ('PENDING', 'LEASED')
                        """)
                .param("eventId", eventId)
                .query(Integer.class)
                .single();
        return count != null && count > 0;
    }
}
