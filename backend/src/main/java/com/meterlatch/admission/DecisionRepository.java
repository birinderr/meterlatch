package com.meterlatch.admission;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class DecisionRepository {

    private final JdbcClient jdbcClient;

    public DecisionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<DecisionRecord> findAcceptedByTenantAndEventId(UUID tenantId, UUID eventId) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, idempotency_key, request_fingerprint, feature, units,
                               period_start, period_end, status, http_status, response_body::text AS response_body, event_id
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId
                          AND event_id = :eventId
                          AND status = 'ACCEPTED'
                        """)
                .param("tenantId", tenantId)
                .param("eventId", eventId)
                .query(this::map)
                .optional();
    }

    public Optional<DecisionRecord> findByTenantAndKey(UUID tenantId, String idempotencyKey) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, idempotency_key, request_fingerprint, feature, units,
                               period_start, period_end, status, http_status, response_body::text AS response_body, event_id
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId
                          AND idempotency_key = :idempotencyKey
                        """)
                .param("tenantId", tenantId)
                .param("idempotencyKey", idempotencyKey)
                .query(this::map)
                .optional();
    }

    public boolean insertPlaceholder(
            UUID id,
            UUID tenantId,
            String idempotencyKey,
            String fingerprint,
            String feature,
            int units,
            Instant periodStart,
            Instant periodEnd,
            Instant createdAt
    ) {
        int updated = jdbcClient.sql("""
                        INSERT INTO admission.decisions (
                            id, tenant_id, idempotency_key, request_fingerprint, feature, units,
                            period_start, period_end, status, created_at
                        ) VALUES (
                            :id, :tenantId, :idempotencyKey, :fingerprint, :feature, :units,
                            :periodStart, :periodEnd, 'IN_PROGRESS', :createdAt
                        )
                        ON CONFLICT ON CONSTRAINT uq_decisions_tenant_key DO NOTHING
                        """)
                .param("id", id)
                .param("tenantId", tenantId)
                .param("idempotencyKey", idempotencyKey)
                .param("fingerprint", fingerprint)
                .param("feature", feature)
                .param("units", units)
                .param("periodStart", Timestamp.from(periodStart))
                .param("periodEnd", Timestamp.from(periodEnd))
                .param("createdAt", Timestamp.from(createdAt))
                .update();
        return updated == 1;
    }

    public void finalizeAccepted(
            UUID decisionId,
            UUID eventId,
            String responseBody
    ) {
        int updated = jdbcClient.sql("""
                        UPDATE admission.decisions
                        SET status = 'ACCEPTED',
                            http_status = 200,
                            response_body = CAST(:responseBody AS jsonb),
                            event_id = :eventId
                        WHERE id = :id
                          AND status = 'IN_PROGRESS'
                        """)
                .param("responseBody", responseBody)
                .param("eventId", eventId)
                .param("id", decisionId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Failed to finalize accepted decision " + decisionId);
        }
    }

    public void finalizeQuotaExceeded(UUID decisionId, String responseBody) {
        int updated = jdbcClient.sql("""
                        UPDATE admission.decisions
                        SET status = 'QUOTA_EXCEEDED',
                            http_status = 429,
                            response_body = CAST(:responseBody AS jsonb)
                        WHERE id = :id
                          AND status = 'IN_PROGRESS'
                        """)
                .param("responseBody", responseBody)
                .param("id", decisionId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Failed to finalize quota rejection " + decisionId);
        }
    }

    private DecisionRecord map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Timestamp periodStart = rs.getTimestamp("period_start");
        Timestamp periodEnd = rs.getTimestamp("period_end");
        return new DecisionRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("idempotency_key"),
                rs.getString("request_fingerprint"),
                rs.getString("feature"),
                rs.getInt("units"),
                periodStart.toInstant(),
                periodEnd.toInstant(),
                rs.getString("status"),
                (Integer) rs.getObject("http_status"),
                rs.getString("response_body"),
                rs.getObject("event_id", UUID.class)
        );
    }
}
