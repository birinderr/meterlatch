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

    public Optional<LedgerRow> find(UUID eventId) {
        return jdbcClient.sql("""
                        SELECT event_id, tenant_id, feature, period_start, units, accepted_at, processed_at
                        FROM metering.usage_ledger
                        WHERE event_id = :eventId
                        """)
                .param("eventId", eventId)
                .query((rs, rowNum) -> new LedgerRow(
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("feature"),
                        rs.getTimestamp("period_start").toInstant(),
                        rs.getInt("units"),
                        rs.getTimestamp("accepted_at").toInstant(),
                        rs.getTimestamp("processed_at").toInstant()
                ))
                .optional();
    }

    public record LedgerRow(
            UUID eventId,
            UUID tenantId,
            String feature,
            Instant periodStart,
            int units,
            Instant acceptedAt,
            Instant processedAt
    ) {
    }
}
