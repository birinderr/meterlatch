package com.meterlatch.support;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.admission.PlanRepository;
import com.meterlatch.admission.PlanSnapshot;
import com.meterlatch.admission.auth.ApiKeyHasher;
import com.meterlatch.admission.auth.TenantRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Component
public class AdmissionFixture {

    private final TenantRepository tenantRepository;
    private final PlanRepository planRepository;
    private final ApiKeyHasher hasher;
    private final JdbcClient jdbcClient;
    private final Clock clock;

    public AdmissionFixture(
            TenantRepository tenantRepository,
            PlanRepository planRepository,
            ApiKeyHasher hasher,
            JdbcClient jdbcClient,
            Clock clock
    ) {
        this.tenantRepository = tenantRepository;
        this.planRepository = planRepository;
        this.hasher = hasher;
        this.jdbcClient = jdbcClient;
        this.clock = clock;
    }

    public SeededTenant createTenant(String name, String rawApiKey, int monthlyLimit) {
        return createTenant(name, rawApiKey, monthlyLimit, 10_000, 60);
    }

    public SeededTenant createTenant(
            String name,
            String rawApiKey,
            int monthlyLimit,
            int rateLimit,
            int rateWindowSeconds
    ) {
        UUID tenantId = UUID.randomUUID();
        tenantRepository.insert(tenantId, name, hasher.hash(rawApiKey), clock.instant());
        String planName = "plan-" + tenantId;
        UUID planId = UUID.randomUUID();
        planRepository.insertPlan(planId, planName, monthlyLimit, rateLimit, rateWindowSeconds);
        PlanSnapshot snapshot = new PlanSnapshot(monthlyLimit, rateLimit, rateWindowSeconds);
        Instant now = clock.instant();
        BillingPeriod current = BillingPeriod.containing(now);
        BillingPeriod next = BillingPeriod.containing(current.end());
        planRepository.insertTenantPlan(tenantId, planId, current.start(), current.end(), snapshot);
        planRepository.insertTenantPlan(tenantId, planId, next.start(), next.end(), snapshot);
        return new SeededTenant(tenantId, rawApiKey, monthlyLimit);
    }

    public Counts counts(UUID tenantId) {
        int used = jdbcClient.sql("""
                        SELECT COALESCE(SUM(used_units), 0)
                        FROM admission.quota_buckets
                        WHERE tenant_id = :tenantId
                        """)
                .param("tenantId", tenantId)
                .query(Integer.class)
                .single();
        int accepted = jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId AND status = 'ACCEPTED'
                        """)
                .param("tenantId", tenantId)
                .query(Integer.class)
                .single();
        int rejected = jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId AND status = 'QUOTA_EXCEEDED'
                        """)
                .param("tenantId", tenantId)
                .query(Integer.class)
                .single();
        int outbox = jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM admission.outbox
                        WHERE tenant_id = :tenantId
                        """)
                .param("tenantId", tenantId)
                .query(Integer.class)
                .single();
        int inProgress = jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM admission.decisions
                        WHERE tenant_id = :tenantId AND status = 'IN_PROGRESS'
                        """)
                .param("tenantId", tenantId)
                .query(Integer.class)
                .single();
        return new Counts(used, accepted, rejected, outbox, inProgress);
    }

    public record SeededTenant(UUID tenantId, String apiKey, int monthlyLimit) {
    }

    public record Counts(int usedUnits, int accepted, int rejected, int outbox, int inProgress) {
    }
}
