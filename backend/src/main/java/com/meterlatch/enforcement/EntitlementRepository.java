package com.meterlatch.enforcement;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Reads what a customer may use. Every query is limited to one project. */
@Repository
public class EntitlementRepository {

    private final JdbcClient jdbcClient;

    public EntitlementRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<CustomerRow> findCustomer(UUID projectId, String externalId) {
        return jdbcClient.sql("""
                        SELECT id, status FROM control.customers
                        WHERE project_id = :projectId AND external_id = :externalId
                        """)
                .param("projectId", projectId)
                .param("externalId", externalId)
                .query((rs, rowNum) -> new CustomerRow(
                        rs.getObject("id", UUID.class), "ACTIVE".equals(rs.getString("status"))))
                .optional();
    }

    /**
     * Holds the customer's plan and status still until commit. Requests share this lock with each
     * other; only a change to the customer waits for them.
     */
    public boolean lockActiveCustomer(UUID projectId, UUID customerId) {
        return jdbcClient.sql("""
                        SELECT status FROM control.customers
                        WHERE project_id = :projectId AND id = :id
                        FOR SHARE
                        """)
                .param("projectId", projectId)
                .param("id", customerId)
                .query(String.class)
                .optional()
                .filter("ACTIVE"::equals)
                .isPresent();
    }

    public Optional<UUID> findMeterId(UUID projectId, String meterKey) {
        return jdbcClient.sql("SELECT id FROM control.meters WHERE project_id = :projectId AND key = :key")
                .param("projectId", projectId)
                .param("key", meterKey)
                .query(UUID.class)
                .optional();
    }

    /** Empty when the customer has no plan for the month; {@code limit} is null when the plan omits the meter. */
    public Optional<PlanForMeter> findPlan(UUID projectId, UUID customerId, UUID meterId, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT a.plan_version_id, l.monthly_quota, l.rate_limit_requests, l.rate_window_seconds
                        FROM (
                            SELECT plan_version_id
                            FROM control.customer_plan_assignments
                            WHERE project_id = :projectId
                              AND customer_id = :customerId
                              AND effective_period_start <= :periodStart
                            ORDER BY effective_period_start DESC
                            LIMIT 1
                        ) a
                        LEFT JOIN control.plan_meter_limits l
                          ON l.project_id = :projectId
                         AND l.plan_version_id = a.plan_version_id
                         AND l.meter_id = :meterId
                        """)
                .param("projectId", projectId)
                .param("customerId", customerId)
                .param("meterId", meterId)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> {
                    UUID versionId = rs.getObject("plan_version_id", UUID.class);
                    Long quota = rs.getObject("monthly_quota", Long.class);
                    return new PlanForMeter(quota == null ? null : new MeterLimit(
                            versionId, quota, rs.getInt("rate_limit_requests"), rs.getInt("rate_window_seconds")));
                })
                .optional();
    }

    public record CustomerRow(UUID id, boolean active) {
    }

    public record PlanForMeter(MeterLimit limit) {
    }

    public record MeterLimit(UUID planVersionId, long monthlyQuota, int rateLimitRequests, int rateWindowSeconds) {
    }
}
