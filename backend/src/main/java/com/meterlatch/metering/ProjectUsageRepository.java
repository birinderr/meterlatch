package com.meterlatch.metering;

import com.meterlatch.outbox.ProjectUsageEvent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Repository
public class ProjectUsageRepository {

    /** Percent of the monthly quota. */
    private static final List<Integer> ALERT_THRESHOLDS = List.of(80, 100);

    private final JdbcClient jdbcClient;

    public ProjectUsageRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** A message that was altered, or never accepted here, must not change anyone's totals. */
    public boolean matchesReceipt(ProjectUsageEvent event) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM admission.project_decisions d
                            JOIN admission.project_quota_buckets b
                              USING (project_id, customer_id, meter_id, period_start)
                            WHERE d.event_id = :eventId
                              AND d.status = 'ACCEPTED'
                              AND project_id = :projectId
                              AND customer_id = :customerId
                              AND meter_id = :meterId
                              AND period_start = :periodStart
                              AND d.units = :units
                              AND d.created_at = :acceptedAt
                              AND b.plan_version_id = :planVersionId
                              AND b.quota_limit = :quotaLimit
                        )
                        """)
                .param("eventId", event.eventId())
                .param("projectId", event.projectId())
                .param("customerId", event.customerId())
                .param("meterId", event.meterId())
                .param("periodStart", Timestamp.from(event.periodStart()))
                .param("units", event.units())
                .param("acceptedAt", Timestamp.from(event.acceptedAt()))
                .param("planVersionId", event.planVersionId())
                .param("quotaLimit", event.quotaLimit())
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

    /** Returns the month's new total. */
    public long addToProjection(ProjectUsageEvent event, Instant processedAt) {
        return jdbcClient.sql("""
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
                        RETURNING total_units
                        """)
                .param("projectId", event.projectId())
                .param("customerId", event.customerId())
                .param("meterId", event.meterId())
                .param("periodStart", Timestamp.from(event.periodStart()))
                .param("units", event.units())
                .param("processedAt", Timestamp.from(processedAt))
                .query(Long.class)
                .single();
    }

    /** Uses the UTC day the request was accepted, however late the event arrives. */
    public void addToDay(ProjectUsageEvent event) {
        jdbcClient.sql("""
                        INSERT INTO metering.project_daily_usage AS d (
                            project_id, customer_id, meter_id, usage_day, total_units, event_count
                        ) VALUES (
                            :projectId, :customerId, :meterId, :usageDay, :units, 1
                        )
                        ON CONFLICT (project_id, customer_id, meter_id, usage_day) DO UPDATE
                        SET total_units = d.total_units + EXCLUDED.total_units,
                            event_count = d.event_count + 1
                        """)
                .param("projectId", event.projectId())
                .param("customerId", event.customerId())
                .param("meterId", event.meterId())
                .param("usageDay", LocalDate.ofInstant(event.acceptedAt(), ZoneOffset.UTC))
                .param("units", event.units())
                .update();
    }

    /** Creates each alert at most once per customer, meter and month. */
    public void createAlerts(ProjectUsageEvent event, long totalUnits, Instant now) {
        for (int threshold : ALERT_THRESHOLDS) {
            if (totalUnits * 100 < event.quotaLimit() * threshold) {
                continue;
            }
            jdbcClient.sql("""
                            INSERT INTO metering.usage_alerts (
                                id, project_id, customer_id, meter_id, period_start,
                                threshold, used_units, quota_limit, created_at
                            ) VALUES (
                                :id, :projectId, :customerId, :meterId, :periodStart,
                                :threshold, :usedUnits, :quotaLimit, :now
                            )
                            ON CONFLICT ON CONSTRAINT uq_usage_alerts_threshold DO NOTHING
                            """)
                    .param("id", UUID.randomUUID())
                    .param("projectId", event.projectId())
                    .param("customerId", event.customerId())
                    .param("meterId", event.meterId())
                    .param("periodStart", Timestamp.from(event.periodStart()))
                    .param("threshold", threshold)
                    .param("usedUnits", totalUnits)
                    .param("quotaLimit", event.quotaLimit())
                    .param("now", Timestamp.from(now))
                    .update();
        }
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
