package com.meterlatch.outbox;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Repository
public class OutboxRepository {

    private final JdbcClient jdbcClient;

    public OutboxRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void insertPending(
            UUID publicationId,
            UUID eventId,
            UUID tenantId,
            String topic,
            String partitionKey,
            String payloadJson,
            Instant createdAt
    ) {
        insertPending(publicationId, eventId, tenantId, topic, partitionKey, payloadJson, createdAt, createdAt);
    }

    public void insertPending(
            UUID publicationId,
            UUID eventId,
            UUID tenantId,
            String topic,
            String partitionKey,
            String payloadJson,
            Instant createdAt,
            Instant nextAttemptAt
    ) {
        jdbcClient.sql("""
                        INSERT INTO admission.outbox (
                            id, event_id, tenant_id, topic, partition_key, payload,
                            state, attempts, next_attempt_at, created_at
                        ) VALUES (
                            :id, :eventId, :tenantId, :topic, :partitionKey, CAST(:payload AS jsonb),
                            'PENDING', 0, :nextAttemptAt, :createdAt
                        )
                        """)
                .param("id", publicationId)
                .param("eventId", eventId)
                .param("tenantId", tenantId)
                .param("topic", topic)
                .param("partitionKey", partitionKey)
                .param("payload", payloadJson)
                .param("createdAt", Timestamp.from(createdAt))
                .param("nextAttemptAt", Timestamp.from(nextAttemptAt))
                .update();
    }

    public void insertPendingForProject(
            UUID publicationId,
            UUID eventId,
            UUID projectId,
            String topic,
            String partitionKey,
            String payloadJson,
            Instant createdAt
    ) {
        jdbcClient.sql("""
                        INSERT INTO admission.outbox (
                            id, event_id, project_id, topic, partition_key, payload,
                            state, attempts, next_attempt_at, created_at
                        ) VALUES (
                            :id, :eventId, :projectId, :topic, :partitionKey, CAST(:payload AS jsonb),
                            'PENDING', 0, :createdAt, :createdAt
                        )
                        """)
                .param("id", publicationId)
                .param("eventId", eventId)
                .param("projectId", projectId)
                .param("topic", topic)
                .param("partitionKey", partitionKey)
                .param("payload", payloadJson)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    public boolean existsForTenant(UUID tenantId, UUID eventId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM admission.outbox
                            WHERE tenant_id = :tenantId AND event_id = :eventId
                        )
                        """)
                .param("tenantId", tenantId)
                .param("eventId", eventId)
                .query(Boolean.class)
                .single();
    }

    /** Makes a held event publishable now. Returns false when nothing was being held. */
    public boolean releaseDeferred(UUID tenantId, UUID eventId, Instant now) {
        return jdbcClient.sql("""
                        UPDATE admission.outbox
                        SET next_attempt_at = :now
                        WHERE tenant_id = :tenantId
                          AND event_id = :eventId
                          AND state = 'PENDING'
                          AND next_attempt_at > :now
                        """)
                .param("now", Timestamp.from(now))
                .param("tenantId", tenantId)
                .param("eventId", eventId)
                .update() > 0;
    }
}
