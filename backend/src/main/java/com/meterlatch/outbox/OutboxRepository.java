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
        jdbcClient.sql("""
                        INSERT INTO admission.outbox (
                            id, event_id, tenant_id, topic, partition_key, payload,
                            state, attempts, next_attempt_at, created_at
                        ) VALUES (
                            :id, :eventId, :tenantId, :topic, :partitionKey, CAST(:payload AS jsonb),
                            'PENDING', 0, :createdAt, :createdAt
                        )
                        """)
                .param("id", publicationId)
                .param("eventId", eventId)
                .param("tenantId", tenantId)
                .param("topic", topic)
                .param("partitionKey", partitionKey)
                .param("payload", payloadJson)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }
}
