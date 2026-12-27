package com.meterlatch.reconciliation;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.outbox.ProjectUsageEvent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ProjectReconciliationRepository {

    private final JdbcClient jdbcClient;

    public ProjectReconciliationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Compares the five records customer by customer before adding them up, so a surplus for one
     * customer cannot hide a shortage for another.
     */
    public Comparison compare(UUID projectId, UUID meterId, BillingPeriod period) {
        return jdbcClient.sql("""
                        WITH parts AS (
                            SELECT customer_id, used_units AS quota, 0 AS accepted, 0 AS ledger, 0 AS ledger_events,
                                   0 AS projected, 0 AS projected_events, 0 AS daily, 0 AS duplicates
                            FROM admission.project_quota_buckets
                            WHERE project_id = :projectId AND meter_id = :meterId AND period_start = :periodStart
                            UNION ALL
                            SELECT customer_id, 0, units, 0, 0, 0, 0, 0, 0
                            FROM admission.project_decisions
                            WHERE project_id = :projectId AND meter_id = :meterId AND period_start = :periodStart
                              AND status = 'ACCEPTED'
                            UNION ALL
                            SELECT customer_id, 0, 0, units, 1, 0, 0, 0, 0
                            FROM metering.project_usage_ledger
                            WHERE project_id = :projectId AND meter_id = :meterId AND period_start = :periodStart
                            UNION ALL
                            SELECT customer_id, 0, 0, 0, 0, total_units, event_count, 0, duplicate_deliveries
                            FROM metering.project_usage_projection
                            WHERE project_id = :projectId AND meter_id = :meterId AND period_start = :periodStart
                            UNION ALL
                            SELECT customer_id, 0, 0, 0, 0, 0, 0, total_units, 0
                            FROM metering.project_daily_usage
                            WHERE project_id = :projectId AND meter_id = :meterId
                              AND usage_day >= (CAST(:periodStart AS timestamptz) AT TIME ZONE 'UTC')::date
                              AND usage_day < (CAST(:periodEnd AS timestamptz) AT TIME ZONE 'UTC')::date
                        ), per_customer AS (
                            SELECT customer_id, SUM(quota) AS quota, SUM(accepted) AS accepted,
                                   SUM(ledger) AS ledger, SUM(ledger_events) AS ledger_events,
                                   SUM(projected) AS projected, SUM(projected_events) AS projected_events,
                                   SUM(daily) AS daily, SUM(duplicates) AS duplicates
                            FROM parts
                            GROUP BY customer_id
                        )
                        SELECT COALESCE(SUM(quota), 0) AS quota, COALESCE(SUM(accepted), 0) AS accepted,
                               COALESCE(SUM(ledger), 0) AS ledger, COALESCE(SUM(projected), 0) AS projected,
                               COALESCE(SUM(daily), 0) AS daily, COALESCE(SUM(duplicates), 0) AS duplicates,
                               COUNT(*) FILTER (
                                   WHERE quota <> accepted OR ledger > accepted OR ledger <> projected
                                      OR ledger_events <> projected_events OR ledger <> daily
                               ) AS mismatched
                        FROM per_customer
                        """)
                .param("projectId", projectId)
                .param("meterId", meterId)
                .param("periodStart", Timestamp.from(period.start()))
                .param("periodEnd", Timestamp.from(period.end()))
                .query((rs, rowNum) -> new Comparison(
                        rs.getLong("quota"),
                        rs.getLong("accepted"),
                        rs.getLong("ledger"),
                        rs.getLong("projected"),
                        rs.getLong("daily"),
                        rs.getLong("duplicates"),
                        rs.getLong("mismatched")
                ))
                .single();
    }

    /** Accepted requests that have not reached the ledger, oldest first. */
    public List<MissingRow> missing(UUID projectId, UUID meterId, Instant periodStart, int limit) {
        return jdbcClient.sql("""
                        SELECT d.event_id, d.units, d.created_at, c.external_id, COUNT(*) OVER () AS total,
                               (SELECT o.state FROM admission.outbox o WHERE o.event_id = d.event_id
                                ORDER BY o.created_at DESC LIMIT 1) AS outbox_state
                        FROM admission.project_decisions d
                        JOIN control.customers c ON c.id = d.customer_id
                        LEFT JOIN metering.project_usage_ledger l ON l.event_id = d.event_id
                        WHERE d.project_id = :projectId AND d.meter_id = :meterId AND d.period_start = :periodStart
                          AND d.status = 'ACCEPTED' AND l.event_id IS NULL
                        ORDER BY d.created_at, d.id
                        LIMIT :limit
                        """)
                .param("projectId", projectId)
                .param("meterId", meterId)
                .param("periodStart", Timestamp.from(periodStart))
                .param("limit", limit)
                .query((rs, rowNum) -> new MissingRow(
                        rs.getObject("event_id", UUID.class),
                        rs.getString("external_id"),
                        rs.getInt("units"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getString("outbox_state"),
                        rs.getLong("total")
                ))
                .list();
    }

    /** Rebuilds the original event, with its original ID, from the stored decision. */
    public Optional<ProjectUsageEvent> originalEvent(UUID projectId, UUID eventId) {
        return jdbcClient.sql("""
                        SELECT d.event_id, d.customer_id, d.meter_id, d.period_start, d.units, d.created_at,
                               b.plan_version_id, b.quota_limit
                        FROM admission.project_decisions d
                        JOIN admission.project_quota_buckets b
                          ON b.project_id = d.project_id AND b.customer_id = d.customer_id
                         AND b.meter_id = d.meter_id AND b.period_start = d.period_start
                        WHERE d.project_id = :projectId AND d.event_id = :eventId AND d.status = 'ACCEPTED'
                        """)
                .param("projectId", projectId)
                .param("eventId", eventId)
                .query((rs, rowNum) -> new ProjectUsageEvent(
                        ProjectUsageEvent.SCHEMA_VERSION,
                        rs.getObject("event_id", UUID.class),
                        ProjectUsageEvent.TYPE,
                        projectId,
                        rs.getObject("customer_id", UUID.class),
                        rs.getObject("meter_id", UUID.class),
                        rs.getObject("plan_version_id", UUID.class),
                        rs.getTimestamp("period_start").toInstant(),
                        rs.getLong("quota_limit"),
                        rs.getInt("units"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .optional();
    }

    public boolean ledgerContains(UUID projectId, UUID eventId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM metering.project_usage_ledger
                            WHERE project_id = :projectId AND event_id = :eventId
                        )
                        """)
                .param("projectId", projectId)
                .param("eventId", eventId)
                .query(Boolean.class)
                .single();
    }

    public record Comparison(
            long quotaUnits, long acceptedUnits, long ledgerUnits, long projectedUnits,
            long dailyUnits, long duplicateDeliveries, long mismatchedCustomers
    ) {
    }

    /** {@code total} counts every missing event, not only the rows returned. */
    public record MissingRow(
            UUID eventId, String customerId, int units, Instant acceptedAt, String outboxState, long total
    ) {
    }
}
