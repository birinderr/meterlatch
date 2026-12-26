package com.meterlatch.admission;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class QuotaRepository {

    private final JdbcClient jdbcClient;

    public QuotaRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void insertBucketIfAbsent(
            UUID tenantId,
            String feature,
            Instant periodStart,
            Instant periodEnd,
            int quotaLimit,
            Instant updatedAt
    ) {
        jdbcClient.sql("""
                        INSERT INTO admission.quota_buckets (
                            tenant_id, feature, period_start, period_end, quota_limit, used_units, updated_at
                        ) VALUES (
                            :tenantId, :feature, :periodStart, :periodEnd, :quotaLimit, 0, :updatedAt
                        )
                        ON CONFLICT (tenant_id, feature, period_start) DO NOTHING
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .param("periodEnd", Timestamp.from(periodEnd))
                .param("quotaLimit", quotaLimit)
                .param("updatedAt", Timestamp.from(updatedAt))
                .update();
    }

    public Optional<QuotaBucket> consumeIfAvailable(
            UUID tenantId,
            String feature,
            Instant periodStart,
            int units,
            Instant updatedAt
    ) {
        return jdbcClient.sql("""
                        UPDATE admission.quota_buckets
                        SET used_units = used_units + :units,
                            updated_at = :updatedAt
                        WHERE tenant_id = :tenantId
                          AND feature = :feature
                          AND period_start = :periodStart
                          AND used_units <= quota_limit - :units
                        RETURNING used_units, quota_limit, period_end
                        """)
                .param("units", units)
                .param("updatedAt", Timestamp.from(updatedAt))
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new QuotaBucket(
                        rs.getInt("used_units"),
                        rs.getInt("quota_limit"),
                        rs.getTimestamp("period_end").toInstant()
                ))
                .optional();
    }

    public Optional<QuotaBucket> find(UUID tenantId, String feature, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT used_units, quota_limit, period_end
                        FROM admission.quota_buckets
                        WHERE tenant_id = :tenantId
                          AND feature = :feature
                          AND period_start = :periodStart
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new QuotaBucket(
                        rs.getInt("used_units"),
                        rs.getInt("quota_limit"),
                        rs.getTimestamp("period_end").toInstant()
                ))
                .optional();
    }
}
