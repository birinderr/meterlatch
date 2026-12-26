package com.meterlatch.admission;

import com.meterlatch.admission.auth.ApiKeyHasher;
import com.meterlatch.admission.auth.TenantRepository;
import com.meterlatch.common.MeterLatchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Component
@Profile("local")
public class LocalSeedRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LocalSeedRunner.class);
    private static final String PLAN_NAME = "documentapi-demo";

    private final MeterLatchProperties properties;
    private final ApiKeyHasher hasher;
    private final TenantRepository tenantRepository;
    private final PlanRepository planRepository;
    private final Clock clock;

    public LocalSeedRunner(
            MeterLatchProperties properties,
            ApiKeyHasher hasher,
            TenantRepository tenantRepository,
            PlanRepository planRepository,
            Clock clock
    ) {
        this.properties = properties;
        this.hasher = hasher;
        this.tenantRepository = tenantRepository;
        this.planRepository = planRepository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!properties.localSeed().enabled()) {
            return;
        }
        String apiKey = properties.localSeed().apiKey();
        String hash = hasher.hash(apiKey);
        if (tenantRepository.findByApiKeyHash(hash).isPresent()) {
            ensureCurrentPlan(tenantRepository.findByApiKeyHash(hash).orElseThrow().tenantId());
            return;
        }

        UUID tenantId = UUID.fromString("6b4a7c72-c4fa-4886-9650-9e3461ea6dcb");
        tenantRepository.insert(tenantId, properties.localSeed().tenantName(), hash, clock.instant());
        ensureCurrentPlan(tenantId);
        log.info("Seeded local synthetic tenant {} for DocumentAPI. Use the configured local API key for curl.", tenantId);
    }

    private void ensureCurrentPlan(UUID tenantId) {
        Instant now = clock.instant();
        BillingPeriod current = BillingPeriod.containing(now);
        BillingPeriod next = BillingPeriod.containing(current.end());
        planRepository.insertPlan(
                UUID.fromString("11111111-1111-4111-8111-111111111111"),
                PLAN_NAME,
                properties.localSeed().monthlyLimit(),
                properties.localSeed().rateLimit(),
                properties.localSeed().rateWindowSeconds()
        );
        UUID planId = planRepository.findPlanIdByName(PLAN_NAME).orElseThrow();
        PlanSnapshot snapshot = new PlanSnapshot(
                properties.localSeed().monthlyLimit(),
                properties.localSeed().rateLimit(),
                properties.localSeed().rateWindowSeconds()
        );
        planRepository.insertTenantPlan(tenantId, planId, current.start(), current.end(), snapshot);
        planRepository.insertTenantPlan(tenantId, planId, next.start(), next.end(), snapshot);
    }
}
