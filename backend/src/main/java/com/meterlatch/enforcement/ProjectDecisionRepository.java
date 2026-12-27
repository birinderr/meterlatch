package com.meterlatch.enforcement;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.enforcement.EntitlementResolver.UsageTarget;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ProjectDecisionRepository {

    private final JdbcClient jdbcClient;

    public ProjectDecisionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<StoredDecision> find(UUID projectId, UUID customerId, String idempotencyKey) {
        return jdbcClient.sql("""
                        SELECT request_fingerprint, status, response_body::text AS response_body
                        FROM admission.project_decisions
                        WHERE project_id = :projectId
                          AND customer_id = :customerId
                          AND idempotency_key = :idempotencyKey
                        """)
                .param("projectId", projectId)
                .param("customerId", customerId)
                .param("idempotencyKey", idempotencyKey)
                .query((rs, rowNum) -> new StoredDecision(
                        rs.getString("request_fingerprint"),
                        rs.getString("status"),
                        rs.getString("response_body")
                ))
                .optional();
    }

    /** Returns false when another request already owns this idempotency key. */
    public boolean reserve(UUID id, UsageTarget target, Reservation reservation, BillingPeriod period, Instant now) {
        return jdbcClient.sql("""
                        INSERT INTO admission.project_decisions (
                            id, project_id, customer_id, meter_id, integration_key_id, idempotency_key,
                            request_fingerprint, units, period_start, period_end, status, created_at
                        ) VALUES (
                            :id, :projectId, :customerId, :meterId, :keyId, :idempotencyKey,
                            :fingerprint, :units, :periodStart, :periodEnd, 'IN_PROGRESS', :createdAt
                        )
                        ON CONFLICT ON CONSTRAINT uq_project_decisions_key DO NOTHING
                        """)
                .param("id", id)
                .param("projectId", target.projectId())
                .param("customerId", target.customerId())
                .param("meterId", target.meterId())
                .param("keyId", reservation.integrationKeyId())
                .param("idempotencyKey", reservation.idempotencyKey())
                .param("fingerprint", reservation.fingerprint())
                .param("units", reservation.units())
                .param("periodStart", Timestamp.from(period.start()))
                .param("periodEnd", Timestamp.from(period.end()))
                .param("createdAt", Timestamp.from(now))
                .update() == 1;
    }

    /** {@code eventId} is null for a refusal, which never produces an event. */
    public void complete(UUID id, String status, String responseBody, UUID eventId) {
        int updated = jdbcClient.sql("""
                        UPDATE admission.project_decisions
                        SET status = :status,
                            response_body = CAST(:responseBody AS jsonb),
                            event_id = :eventId
                        WHERE id = :id AND status = 'IN_PROGRESS'
                        """)
                .param("status", status)
                .param("responseBody", responseBody)
                .param("eventId", eventId)
                .param("id", id)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Failed to complete decision " + id);
        }
    }

    public record Reservation(UUID integrationKeyId, String idempotencyKey, String fingerprint, int units) {
    }

    public record StoredDecision(String fingerprint, String status, String responseBody) {
        public boolean accepted() {
            return "ACCEPTED".equals(status);
        }
    }
}
