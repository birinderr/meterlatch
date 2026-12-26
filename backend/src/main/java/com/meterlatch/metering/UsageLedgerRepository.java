package com.meterlatch.metering;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class UsageLedgerRepository {

    private final JdbcClient jdbcClient;

    public UsageLedgerRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public boolean insertIfAbsent(
            UUID eventId,
            UUID tenantId,
            String feature,
            Instant periodStart,
            int units,
            Instant acceptedAt,
            Instant processedAt
    ) {
        int updated = jdbcClient.sql("""
                        INSERT INTO metering.usage_ledger (
                            event_id, tenant_id, feature, period_start, units, accepted_at, processed_at
                        ) VALUES (
                            :eventId, :tenantId, :feature, :periodStart, :units, :acceptedAt, :processedAt
                        )
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .param("eventId", eventId)
                .param("tenantId", tenantId)
                .param("feature", feature)
                .param("periodStart", Timestamp.from(periodStart))
                .param("units", units)
                .param("acceptedAt", Timestamp.from(acceptedAt))
                .param("processedAt", Timestamp.from(processedAt))
                .update();
        return updated == 1;
    }

    /** The key-share lock blocks demo cleanup until this event's transaction finishes. */
    public Optional<TenantLifetime> lockTenant(UUID tenantId) {
        return jdbcClient.sql("""
                        SELECT demo_expires_at
                        FROM admission.tenants
                        WHERE id = :tenantId
                        FOR KEY SHARE
                        """)
                .param("tenantId", tenantId)
                .query((rs, rowNum) -> new TenantLifetime(rs.getTimestamp("demo_expires_at")))
                .optional();
    }

    public record TenantLifetime(Timestamp demoExpiresAt) {

        boolean expired(Instant now) {
            return demoExpiresAt != null && !now.isBefore(demoExpiresAt.toInstant());
        }
    }
}
