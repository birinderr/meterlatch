package com.meterlatch.enforcement;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.enforcement.EntitlementRepository.MeterLimit;
import com.meterlatch.enforcement.EntitlementResolver.UsageTarget;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ProjectQuotaRepository {

    private final JdbcClient jdbcClient;

    public ProjectQuotaRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** The first request of a month fixes the plan version and limit for that month. */
    public void openBucket(UsageTarget target, BillingPeriod period, MeterLimit limit, Instant now) {
        jdbcClient.sql("""
                        INSERT INTO admission.project_quota_buckets (
                            project_id, customer_id, meter_id, period_start, period_end,
                            plan_version_id, quota_limit, used_units, updated_at
                        ) VALUES (
                            :projectId, :customerId, :meterId, :periodStart, :periodEnd,
                            :planVersionId, :quotaLimit, 0, :now
                        )
                        ON CONFLICT (project_id, customer_id, meter_id, period_start) DO NOTHING
                        """)
                .param("projectId", target.projectId())
                .param("customerId", target.customerId())
                .param("meterId", target.meterId())
                .param("periodStart", Timestamp.from(period.start()))
                .param("periodEnd", Timestamp.from(period.end()))
                .param("planVersionId", limit.planVersionId())
                .param("quotaLimit", limit.monthlyQuota())
                .param("now", Timestamp.from(now))
                .update();
    }

    /** Adds the units only if they still fit. One statement, so racing requests cannot overshoot. */
    public Optional<Bucket> consumeIfAvailable(UsageTarget target, Instant periodStart, int units, Instant now) {
        return jdbcClient.sql("""
                        UPDATE admission.project_quota_buckets
                        SET used_units = used_units + :units, updated_at = :now
                        WHERE project_id = :projectId
                          AND customer_id = :customerId
                          AND meter_id = :meterId
                          AND period_start = :periodStart
                          AND used_units <= quota_limit - :units
                        RETURNING plan_version_id, quota_limit, used_units
                        """)
                .param("units", units)
                .param("now", Timestamp.from(now))
                .param("projectId", target.projectId())
                .param("customerId", target.customerId())
                .param("meterId", target.meterId())
                .param("periodStart", Timestamp.from(periodStart))
                .query(ProjectQuotaRepository::map)
                .optional();
    }

    public Optional<Bucket> find(UsageTarget target, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT plan_version_id, quota_limit, used_units
                        FROM admission.project_quota_buckets
                        WHERE project_id = :projectId
                          AND customer_id = :customerId
                          AND meter_id = :meterId
                          AND period_start = :periodStart
                        """)
                .param("projectId", target.projectId())
                .param("customerId", target.customerId())
                .param("meterId", target.meterId())
                .param("periodStart", Timestamp.from(periodStart))
                .query(ProjectQuotaRepository::map)
                .optional();
    }

    private static Bucket map(ResultSet rs, int rowNum) throws SQLException {
        return new Bucket(
                rs.getObject("plan_version_id", UUID.class),
                rs.getLong("quota_limit"),
                rs.getLong("used_units")
        );
    }

    public record Bucket(UUID planVersionId, long quotaLimit, long usedUnits) {
        public long remaining() {
            return quotaLimit - usedUnits;
        }
    }
}
