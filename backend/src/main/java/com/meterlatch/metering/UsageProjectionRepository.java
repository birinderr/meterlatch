package com.meterlatch.metering;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class UsageProjectionRepository {

    private final JdbcClient jdbcClient;

    public UsageProjectionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void increment(UUID tenantId, String feature, Instant periodStart, int units, Instant processedAt) {
        jdbcClient.sql("""
                        INSERT INTO metering.usage_projection (
                            tenant_id, feature, period_start, total_units, event_count,
                            duplicate_deliveries, last_processed_at
                        ) VALUES (
                            :tenantId, :feature, :periodStart, :units, 1, 0, :processedAt
                        )
                        ON CONFLICT (tenant_id, feature, period_start) DO UPDATE
                        SET total_units = metering.usage_projection.total_units + EXCLUDED.total_units,
                            event_count = metering.usage_projection.event_count + 1,
                            last_processed_at = EXCLUDED.last_processed_at
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .param("units", units)
                .param("processedAt", Timestamp.from(processedAt))
                .update();
    }

    public void recordDuplicate(UUID tenantId, String feature, Instant periodStart) {
        jdbcClient.sql("""
                        UPDATE metering.usage_projection
                        SET duplicate_deliveries = duplicate_deliveries + 1
                        WHERE tenant_id = :tenantId
                          AND feature = :feature
                          AND period_start = :periodStart
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .update();
    }

    public Optional<ProjectionRow> find(UUID tenantId, String feature, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT total_units, event_count, duplicate_deliveries, last_processed_at
                        FROM metering.usage_projection
                        WHERE tenant_id = :tenantId
                          AND feature = :feature
                          AND period_start = :periodStart
                        """)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new ProjectionRow(
                        rs.getInt("total_units"),
                        rs.getInt("event_count"),
                        rs.getInt("duplicate_deliveries"),
                        rs.getTimestamp("last_processed_at").toInstant()
                ))
                .optional();
    }

    public record ProjectionRow(int totalUnits, int eventCount, int duplicateDeliveries, Instant lastProcessedAt) {
    }
}
