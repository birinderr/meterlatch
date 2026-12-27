package com.meterlatch.metering;

import com.meterlatch.outbox.ProjectUsageEvent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Repository
public class ProjectUsageRepository {

    private final JdbcClient jdbcClient;

    public ProjectUsageRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** A message that was altered, or never accepted here, must not change anyone's totals. */
    public boolean matchesReceipt(ProjectUsageEvent event) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM admission.project_decisions
                            WHERE event_id = :eventId
                              AND status = 'ACCEPTED'
                              AND project_id = :projectId
                              AND customer_id = :customerId
                              AND meter_id = :meterId
                              AND period_start = :periodStart
                              AND units = :units
                        )
                        """)
                .param("eventId", event.eventId())
                .param("projectId", event.projectId())
                .param("customerId", event.customerId())
                .param("meterId", event.meterId())
                .param("periodStart", Timestamp.from(event.periodStart()))
                .param("units", event.units())
                .query(Boolean.class)
                .single();
    }

    public boolean insertIfAbsent(ProjectUsageEvent event, Instant processedAt) {
        return jdbcClient.sql("""
                        INSERT INTO metering.project_usage_ledger (
                            event_id, project_id, customer_id, meter_id, plan_version_id,
                            period_start, units, accepted_at, processed_at
                        ) VALUES (
                            :eventId, :projectId, :customerId, :meterId, :planVersionId,
                            :periodStart, :units, :acceptedAt, :processedAt
                        )
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .param("eventId", event.eventId())
                .param("projectId", event.projectId())
                .param("customerId", event.customerId())
                .param("meterId", event.meterId())
                .param("planVersionId", event.planVersionId())
                .param("periodStart", Timestamp.from(event.periodStart()))
                .param("units", event.units())
                .param("acceptedAt", Timestamp.from(event.acceptedAt()))
                .param("processedAt", Timestamp.from(processedAt))
                .update() == 1;
    }

    public void addToProjection(ProjectUsageEvent event, Instant processedAt) {
        jdbcClient.sql("""
                        INSERT INTO metering.project_usage_projection AS p (
                            project_id, customer_id, meter_id, period_start,
                            total_units, event_count, last_processed_at
                        ) VALUES (
                            :projectId, :customerId, :meterId, :periodStart, :units, 1, :processedAt
                        )
                        ON CONFLICT (project_id, customer_id, meter_id, period_start) DO UPDATE
                        SET total_units = p.total_units + EXCLUDED.total_units,
                            event_count = p.event_count + 1,
                            last_processed_at = EXCLUDED.last_processed_at
                        """)
                .param("projectId", event.projectId())
                .param("customerId", event.customerId())
                .param("meterId", event.meterId())
                .param("periodStart", Timestamp.from(event.periodStart()))
                .param("units", event.units())
                .param("processedAt", Timestamp.from(processedAt))
                .update();
    }

    public void recordDuplicate(ProjectUsageEvent event) {
        jdbcClient.sql("""
                        UPDATE metering.project_usage_projection
                        SET duplicate_deliveries = duplicate_deliveries + 1
                        WHERE project_id = :projectId
                          AND customer_id = :customerId
                          AND meter_id = :meterId
                          AND period_start = :periodStart
                        """)
                .param("projectId", event.projectId())
                .param("customerId", event.customerId())
                .param("meterId", event.meterId())
                .param("periodStart", Timestamp.from(event.periodStart()))
                .update();
    }

    public long projectedUnits(UUID projectId, UUID customerId, UUID meterId, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT total_units FROM metering.project_usage_projection
                        WHERE project_id = :projectId
                          AND customer_id = :customerId
                          AND meter_id = :meterId
                          AND period_start = :periodStart
                        """)
                .param("projectId", projectId)
                .param("customerId", customerId)
                .param("meterId", meterId)
                .param("periodStart", Timestamp.from(periodStart))
                .query(Long.class)
                .optional()
                .orElse(0L);
    }
}
