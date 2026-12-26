package com.meterlatch.reconciliation;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ReconciliationRepository {

    private final JdbcClient jdbcClient;

    public ReconciliationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public int quotaUsed(UUID tenantId, String feature, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT COALESCE(SUM(used_units), 0)
                        FROM admission.quota_buckets
                        WHERE tenant_id = :tenantId
                          AND feature = :feature
                          AND period_start = :periodStart
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .query(Integer.class)
                .single();
    }

    public int acceptedDecisionUnits(UUID tenantId, String feature, Instant periodStart) {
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

    public LedgerTotals ledgerTotals(UUID tenantId, String feature, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT COALESCE(SUM(units), 0) AS units, COUNT(*) AS events
                        FROM metering.usage_ledger
                        WHERE tenant_id = :tenantId
                          AND feature = :feature
                          AND period_start = :periodStart
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new LedgerTotals(rs.getInt("units"), rs.getInt("events")))
                .single();
    }

    public ProjectionTotals projectionTotals(UUID tenantId, String feature, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT COALESCE(SUM(total_units), 0) AS units,
                               COALESCE(SUM(event_count), 0) AS events,
                               COALESCE(SUM(duplicate_deliveries), 0) AS duplicates
                        FROM metering.usage_projection
                        WHERE tenant_id = :tenantId
                          AND feature = :feature
                          AND period_start = :periodStart
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new ProjectionTotals(
                        rs.getInt("units"),
                        rs.getInt("events"),
                        rs.getInt("duplicates")
                ))
                .single();
    }

    public List<MissingEvent> missingEvents(UUID tenantId, String feature, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT d.event_id, d.units, d.created_at, o.state AS outbox_state
                        FROM admission.decisions d
                        LEFT JOIN LATERAL (
                            SELECT state
                            FROM admission.outbox ox
                            WHERE ox.event_id = d.event_id
                            ORDER BY ox.created_at DESC
                            LIMIT 1
                        ) o ON TRUE
                        LEFT JOIN metering.usage_ledger l ON l.event_id = d.event_id
                        WHERE d.tenant_id = :tenantId
                          AND d.feature = :feature
                          AND d.period_start = :periodStart
                          AND d.status = 'ACCEPTED'
                          AND l.event_id IS NULL
                        ORDER BY d.created_at ASC
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new MissingEvent(
                        rs.getObject("event_id", UUID.class),
                        rs.getInt("units"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getString("outbox_state")
                ))
                .list();
    }

    public Optional<AcceptedReceipt> findAcceptedReceipt(UUID tenantId, UUID eventId) {
        return jdbcClient.sql("""
                        SELECT event_id, tenant_id, feature, units, period_start, created_at
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId
                          AND event_id = :eventId
                          AND status = 'ACCEPTED'
                        """)
                .param("tenantId", tenantId)
                .param("eventId", eventId)
                .query((rs, rowNum) -> new AcceptedReceipt(
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("feature"),
                        rs.getInt("units"),
                        rs.getTimestamp("period_start").toInstant(),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .optional();
    }

    public boolean ledgerContains(UUID eventId) {
        Integer count = jdbcClient.sql("SELECT COUNT(*) FROM metering.usage_ledger WHERE event_id = :eventId")
                .param("eventId", eventId)
                .query(Integer.class)
                .single();
        return count != null && count > 0;
    }

    public void insertReplayAudit(UUID tenantId, String feature, Instant periodStart, UUID eventId, Instant createdAt) {
        jdbcClient.sql("""
                        INSERT INTO admission.reconciliation_actions (
                            id, tenant_id, feature, period_start, action, event_id, requester, created_at
                        ) VALUES (
                            :id, :tenantId, :feature, :periodStart, 'REPLAY', :eventId, 'tenant', :createdAt
                        )
                        """)
                .param("id", UUID.randomUUID())
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .param("eventId", eventId)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    public record LedgerTotals(int units, int events) {
    }

    public record ProjectionTotals(int units, int events, int duplicates) {
    }

    public record MissingEvent(UUID eventId, int units, Instant acceptedAt, String outboxState) {
    }

    public record AcceptedReceipt(
            UUID eventId,
            UUID tenantId,
            String feature,
            int units,
            Instant periodStart,
            Instant acceptedAt
    ) {
    }
}
