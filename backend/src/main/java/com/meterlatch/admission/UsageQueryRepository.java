package com.meterlatch.admission;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class UsageQueryRepository {

    private final JdbcClient jdbcClient;

    public UsageQueryRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public int acceptedUnits(UUID tenantId, String feature, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT COALESCE(SUM(units), 0)
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId
                          AND feature = :feature
                          AND period_start = :periodStart
                          AND status = 'ACCEPTED'
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .query(Integer.class)
                .single();
    }

    public long countDecisions(UUID tenantId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId
                          AND status IN ('ACCEPTED', 'QUOTA_EXCEEDED')
                        """)
                .param("tenantId", tenantId)
                .query(Long.class)
                .single();
    }

    public List<DecisionView> listDecisions(UUID tenantId, int limit, int offset) {
        return jdbcClient.sql("""
                        SELECT id, idempotency_key, feature, units, status, http_status, event_id,
                               period_start, period_end, created_at
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId
                          AND status IN ('ACCEPTED', 'QUOTA_EXCEEDED')
                        ORDER BY created_at DESC, id DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("tenantId", tenantId)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> new DecisionView(
                        rs.getObject("id", UUID.class),
                        rs.getString("idempotency_key"),
                        rs.getString("feature"),
                        rs.getInt("units"),
                        rs.getString("status"),
                        (Integer) rs.getObject("http_status"),
                        rs.getObject("event_id", UUID.class),
                        rs.getTimestamp("period_start").toInstant(),
                        rs.getTimestamp("period_end").toInstant(),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
    }

    public long countAcceptedEvents(UUID tenantId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId
                          AND status = 'ACCEPTED'
                        """)
                .param("tenantId", tenantId)
                .query(Long.class)
                .single();
    }

    public List<EventView> listEvents(UUID tenantId, int limit, int offset) {
        return jdbcClient.sql("""
                        SELECT d.event_id, d.feature, d.units, d.created_at AS accepted_at,
                               o.state AS outbox_state, o.attempts, o.published_at, o.created_at AS outbox_created_at,
                               l.processed_at
                        FROM admission.decisions d
                        LEFT JOIN LATERAL (
                            SELECT state, attempts, published_at, created_at
                            FROM admission.outbox ox
                            WHERE ox.event_id = d.event_id
                            ORDER BY ox.created_at DESC
                            LIMIT 1
                        ) o ON TRUE
                        LEFT JOIN metering.usage_ledger l ON l.event_id = d.event_id
                        WHERE d.tenant_id = :tenantId
                          AND d.status = 'ACCEPTED'
                        ORDER BY d.created_at DESC, d.event_id DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("tenantId", tenantId)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> new EventView(
                        rs.getObject("event_id", UUID.class),
                        rs.getString("feature"),
                        rs.getInt("units"),
                        rs.getTimestamp("accepted_at").toInstant(),
                        rs.getString("outbox_state"),
                        (Integer) rs.getObject("attempts"),
                        rs.getTimestamp("published_at") == null ? null : rs.getTimestamp("published_at").toInstant(),
                        rs.getTimestamp("outbox_created_at") == null ? null : rs.getTimestamp("outbox_created_at").toInstant(),
                        rs.getTimestamp("processed_at") == null ? null : rs.getTimestamp("processed_at").toInstant()
                ))
                .list();
    }

    public record DecisionView(
            UUID id,
            String idempotencyKey,
            String feature,
            int units,
            String status,
            Integer httpStatus,
            UUID eventId,
            Instant periodStart,
            Instant periodEnd,
            Instant createdAt
    ) {
    }

    public record EventView(
            UUID eventId,
            String feature,
            int units,
            Instant acceptedAt,
            String outboxState,
            Integer attempts,
            Instant publishedAt,
            Instant outboxCreatedAt,
            Instant processedAt
    ) {
    }
}
