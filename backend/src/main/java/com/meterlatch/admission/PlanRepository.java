package com.meterlatch.admission;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PlanRepository {

    private final JdbcClient jdbcClient;

    public PlanRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<PlanSnapshot> findActivePlan(UUID tenantId, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT monthly_limit, rate_limit, rate_window_seconds
                        FROM admission.tenant_plans
                        WHERE tenant_id = :tenantId
                          AND period_start = :periodStart
                        """)
                .param("tenantId", tenantId)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> new PlanSnapshot(
                        rs.getInt("monthly_limit"),
                        rs.getInt("rate_limit"),
                        rs.getInt("rate_window_seconds")
                ))
                .optional();
    }

    public void insertPlan(UUID id, String name, int monthlyLimit, int rateLimit, int windowSeconds) {
        jdbcClient.sql("""
                        INSERT INTO admission.plans (id, name, monthly_limit, rate_limit, rate_window_seconds)
                        VALUES (:id, :name, :monthlyLimit, :rateLimit, :windowSeconds)
                        ON CONFLICT (name) DO NOTHING
                        """)
                .param("id", id)
                .param("name", name)
                .param("monthlyLimit", monthlyLimit)
                .param("rateLimit", rateLimit)
                .param("windowSeconds", windowSeconds)
                .update();
    }

    public Optional<UUID> findPlanIdByName(String name) {
        return jdbcClient.sql("SELECT id FROM admission.plans WHERE name = :name")
                .param("name", name)
                .query(UUID.class)
                .optional();
    }

    public void insertTenantPlan(
            UUID tenantId,
            UUID planId,
            Instant periodStart,
            Instant periodEnd,
            PlanSnapshot snapshot
    ) {
        jdbcClient.sql("""
                        INSERT INTO admission.tenant_plans (
                            tenant_id, plan_id, period_start, period_end,
                            monthly_limit, rate_limit, rate_window_seconds
                        ) VALUES (
                            :tenantId, :planId, :periodStart, :periodEnd,
                            :monthlyLimit, :rateLimit, :windowSeconds
                        )
                        ON CONFLICT (tenant_id, period_start) DO NOTHING
                        """)
                .param("tenantId", tenantId)
                .param("planId", planId)
                .param("periodStart", Timestamp.from(periodStart))
                .param("periodEnd", Timestamp.from(periodEnd))
                .param("monthlyLimit", snapshot.monthlyLimit())
                .param("rateLimit", snapshot.rateLimit())
                .param("windowSeconds", snapshot.rateWindowSeconds())
                .update();
    }
}
