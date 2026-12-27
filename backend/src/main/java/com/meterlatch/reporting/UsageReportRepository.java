package com.meterlatch.reporting;

import com.meterlatch.common.Paging;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Read-only usage queries. Every one is limited to a single project. */
@Repository
public class UsageReportRepository {

    /** Customers who used the meter in the month, or whose plan for that month includes it. */
    private static final String CUSTOMER_USAGE = """
            FROM control.customers c
            LEFT JOIN LATERAL (
                SELECT plan_version_id
                FROM control.customer_plan_assignments
                WHERE project_id = c.project_id AND customer_id = c.id AND effective_period_start <= :periodStart
                ORDER BY effective_period_start DESC
                LIMIT 1
            ) a ON TRUE
            LEFT JOIN control.plan_meter_limits l
              ON l.project_id = c.project_id AND l.plan_version_id = a.plan_version_id AND l.meter_id = :meterId
            LEFT JOIN admission.project_quota_buckets b
              ON b.project_id = c.project_id AND b.customer_id = c.id
             AND b.meter_id = :meterId AND b.period_start = :periodStart
            LEFT JOIN metering.project_usage_projection p
              ON p.project_id = c.project_id AND p.customer_id = c.id
             AND p.meter_id = :meterId AND p.period_start = :periodStart
            WHERE c.project_id = :projectId AND COALESCE(b.quota_limit, l.monthly_quota) IS NOT NULL
            """;

    private static final String DECISION_FILTER = """
            WHERE d.project_id = :projectId
              AND d.status <> 'IN_PROGRESS'
              AND d.period_start = :periodStart
              AND (CAST(:meterId AS uuid) IS NULL OR d.meter_id = CAST(:meterId AS uuid))
              AND (CAST(:customerId AS uuid) IS NULL OR d.customer_id = CAST(:customerId AS uuid))
              AND (CAST(:status AS text) IS NULL OR d.status = CAST(:status AS text))
            """;

    private final JdbcClient jdbcClient;

    public UsageReportRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Totals totals(UUID projectId, UUID meterId, Instant periodStart) {
        return jdbcClient.sql("SELECT COUNT(*) AS customers, COALESCE(SUM(b.used_units), 0) AS used, "
                        + "COALESCE(SUM(p.total_units), 0) AS projected, "
                        + "MAX(p.last_processed_at) AS last_processed_at " + CUSTOMER_USAGE)
                .param("projectId", projectId)
                .param("meterId", meterId)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new Totals(
                        rs.getLong("customers"),
                        rs.getLong("used"),
                        rs.getLong("projected"),
                        instantOrNull(rs, "last_processed_at")
                ))
                .single();
    }

    public RequestCounts requestCounts(UUID projectId, UUID meterId, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FILTER (WHERE d.status = 'ACCEPTED') AS accepted,
                               COUNT(*) FILTER (WHERE d.status = 'QUOTA_EXCEEDED') AS refused,
                               COALESCE(SUM(d.units) FILTER (
                                   WHERE d.status = 'ACCEPTED' AND l.event_id IS NULL), 0) AS pending
                        FROM admission.project_decisions d
                        LEFT JOIN metering.project_usage_ledger l ON l.event_id = d.event_id
                        WHERE d.project_id = :projectId AND d.meter_id = :meterId AND d.period_start = :periodStart
                        """)
                .param("projectId", projectId)
                .param("meterId", meterId)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new RequestCounts(
                        rs.getLong("accepted"), rs.getLong("refused"), rs.getLong("pending")))
                .single();
    }

    /** Closest to their limit first. */
    public List<CustomerUsage> customers(UUID projectId, UUID meterId, Instant periodStart, Paging paging) {
        return jdbcClient.sql("""
                        SELECT c.id, c.external_id, c.display_name,
                               COALESCE(b.quota_limit, l.monthly_quota) AS quota_limit,
                               COALESCE(b.used_units, 0) AS used,
                               COALESCE(p.total_units, 0) AS projected
                        """ + CUSTOMER_USAGE + """
                        ORDER BY COALESCE(b.used_units, 0)::numeric / COALESCE(b.quota_limit, l.monthly_quota) DESC,
                                 c.external_id
                        LIMIT :size OFFSET :offset
                        """)
                .param("projectId", projectId)
                .param("meterId", meterId)
                .param("periodStart", Timestamp.from(periodStart))
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query((rs, rowNum) -> new CustomerUsage(
                        rs.getObject("id", UUID.class),
                        rs.getString("external_id"),
                        rs.getString("display_name"),
                        rs.getLong("quota_limit"),
                        rs.getLong("used"),
                        rs.getLong("projected")
                ))
                .list();
    }

    /** One customer's allowance on every meter their plan includes, or that they have used. */
    public List<MeterUsage> meters(UUID projectId, UUID customerId, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT m.id, m.key, m.display_name, m.unit_label,
                               COALESCE(b.quota_limit, l.monthly_quota) AS quota_limit,
                               COALESCE(b.used_units, 0) AS used,
                               COALESCE(p.total_units, 0) AS projected
                        FROM control.meters m
                        LEFT JOIN control.plan_meter_limits l
                          ON l.project_id = m.project_id AND l.meter_id = m.id AND l.plan_version_id = (
                              SELECT plan_version_id
                              FROM control.customer_plan_assignments
                              WHERE project_id = :projectId AND customer_id = :customerId
                                AND effective_period_start <= :periodStart
                              ORDER BY effective_period_start DESC
                              LIMIT 1
                          )
                        LEFT JOIN admission.project_quota_buckets b
                          ON b.project_id = m.project_id AND b.meter_id = m.id
                         AND b.customer_id = :customerId AND b.period_start = :periodStart
                        LEFT JOIN metering.project_usage_projection p
                          ON p.project_id = m.project_id AND p.meter_id = m.id
                         AND p.customer_id = :customerId AND p.period_start = :periodStart
                        WHERE m.project_id = :projectId AND COALESCE(b.quota_limit, l.monthly_quota) IS NOT NULL
                        ORDER BY m.key
                        """)
                .param("projectId", projectId)
                .param("customerId", customerId)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new MeterUsage(
                        rs.getObject("id", UUID.class),
                        rs.getString("key"),
                        rs.getString("display_name"),
                        rs.getString("unit_label"),
                        rs.getLong("quota_limit"),
                        rs.getLong("used"),
                        rs.getLong("projected")
                ))
                .list();
    }

    /** Only days with usage; both ends are included. */
    public Map<LocalDate, Long> daily(UUID projectId, UUID meterId, UUID customerId, LocalDate from, LocalDate to) {
        return jdbcClient.sql("""
                        SELECT usage_day, SUM(total_units) AS units
                        FROM metering.project_daily_usage
                        WHERE project_id = :projectId AND meter_id = :meterId
                          AND usage_day BETWEEN :from AND :to
                          AND (CAST(:customerId AS uuid) IS NULL OR customer_id = CAST(:customerId AS uuid))
                        GROUP BY usage_day
                        """)
                .param("projectId", projectId)
                .param("meterId", meterId)
                .param("customerId", customerId)
                .param("from", from)
                .param("to", to)
                .query((rs, rowNum) -> Map.entry(
                        rs.getObject("usage_day", LocalDate.class), rs.getLong("units")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public long countDecisions(UUID projectId, DecisionFilter filter) {
        return bind(jdbcClient.sql("SELECT COUNT(*) FROM admission.project_decisions d " + DECISION_FILTER),
                projectId, filter)
                .query(Long.class)
                .single();
    }

    /** Newest first, with how far each accepted request has travelled. */
    public List<DecisionView> decisions(UUID projectId, DecisionFilter filter, Paging paging) {
        return bind(jdbcClient.sql("""
                        SELECT d.id, d.status, d.units, d.idempotency_key, d.event_id, d.created_at,
                               c.external_id, m.key AS meter_key,
                               o.published_at, o.attempts, l.processed_at
                        FROM admission.project_decisions d
                        JOIN control.customers c ON c.id = d.customer_id
                        JOIN control.meters m ON m.id = d.meter_id
                        LEFT JOIN metering.project_usage_ledger l ON l.event_id = d.event_id
                        LEFT JOIN LATERAL (
                            SELECT MIN(published_at) AS published_at, SUM(attempts) AS attempts
                            FROM admission.outbox
                            WHERE event_id = d.event_id
                        ) o ON TRUE
                        """ + DECISION_FILTER + """
                        ORDER BY d.created_at DESC, d.id
                        LIMIT :size OFFSET :offset
                        """), projectId, filter)
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query((rs, rowNum) -> new DecisionView(
                        rs.getObject("id", UUID.class),
                        rs.getString("status"),
                        rs.getString("external_id"),
                        rs.getString("meter_key"),
                        rs.getInt("units"),
                        rs.getString("idempotency_key"),
                        rs.getObject("event_id", UUID.class),
                        rs.getTimestamp("created_at").toInstant(),
                        instantOrNull(rs, "published_at"),
                        instantOrNull(rs, "processed_at"),
                        rs.getInt("attempts")
                ))
                .list();
    }

    private static JdbcClient.StatementSpec bind(
            JdbcClient.StatementSpec statement, UUID projectId, DecisionFilter filter
    ) {
        return statement
                .param("projectId", projectId)
                .param("periodStart", Timestamp.from(filter.periodStart()))
                .param("meterId", filter.meterId())
                .param("customerId", filter.customerId())
                .param("status", filter.status() == null ? null : filter.status().name());
    }

    private static Instant instantOrNull(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public enum DecisionStatus { ACCEPTED, QUOTA_EXCEEDED }

    /** Null means "any", except for the month. */
    public record DecisionFilter(Instant periodStart, UUID meterId, UUID customerId, DecisionStatus status) {
    }

    public record Totals(long customers, long usedUnits, long projectedUnits, Instant lastProcessedAt) {
    }

    public record RequestCounts(long accepted, long refused, long pendingUnits) {
    }

    /** {@code usedUnits} is exact. {@code projectedUnits} arrives through Kafka and can lag behind it. */
    public record CustomerUsage(
            UUID customerId, String externalId, String displayName,
            long quotaLimit, long usedUnits, long projectedUnits
    ) {
    }

    public record MeterUsage(
            UUID meterId, String meterKey, String displayName, String unitLabel,
            long quotaLimit, long usedUnits, long projectedUnits
    ) {
    }

    /** The times are null until that step has happened, and always for a refusal. */
    public record DecisionView(
            UUID id, String status, String customerId, String meterKey, int units, String operationId,
            UUID eventId, Instant decidedAt, Instant publishedAt, Instant processedAt, int attempts
    ) {
    }
}
