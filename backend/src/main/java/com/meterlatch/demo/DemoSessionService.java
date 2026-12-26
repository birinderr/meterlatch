package com.meterlatch.demo;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.admission.PlanRepository;
import com.meterlatch.admission.PlanSnapshot;
import com.meterlatch.admission.auth.ApiKeyHasher;
import com.meterlatch.admission.auth.TenantRepository;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
@DemoEnabled
public class DemoSessionService {

    private static final Logger log = LoggerFactory.getLogger(DemoSessionService.class);
    private static final String TOKEN_PREFIX = "mld_";
    private static final int TOKEN_BYTES = 32;

    private final DemoProperties properties;
    private final DemoBudget budget;
    private final DemoSessionRepository sessionRepository;
    private final TenantRepository tenantRepository;
    private final PlanRepository planRepository;
    private final ApiKeyHasher hasher;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public DemoSessionService(
            DemoProperties properties,
            DemoBudget budget,
            DemoSessionRepository sessionRepository,
            TenantRepository tenantRepository,
            PlanRepository planRepository,
            ApiKeyHasher hasher,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.properties = properties;
        this.budget = budget;
        this.sessionRepository = sessionRepository;
        this.tenantRepository = tenantRepository;
        this.planRepository = planRepository;
        this.hasher = hasher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public DemoSession create(DemoScenario scenario) {
        budget.takeSession();
        String token = newToken();
        UUID tenantId = UUID.randomUUID();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant expiresAt = now.plus(Duration.ofMinutes(properties.sessionTtlMinutes()));
        transactionTemplate.executeWithoutResult(status -> insertSession(tenantId, scenario, token, now, expiresAt));
        log.info("Created demo session tenantId={} scenario={} expiresAt={}", tenantId, scenario, expiresAt);
        return new DemoSession(
                token,
                scenario,
                expiresAt.toString(),
                properties.maxRunsPerSession(),
                scenario.defaultRequests(),
                scenario.maxRequests(),
                scenario.maxUnits()
        );
    }

    /** Runs at startup and while active; no external cron is needed. */
    @Scheduled(fixedDelayString = "${meterlatch.demo.cleanup-ms:60000}")
    public void deleteExpired() {
        Instant cutoff = clock.instant().minus(Duration.ofMinutes(properties.cleanupGraceMinutes()));
        Integer deleted = transactionTemplate.execute(status -> {
            List<UUID> expired = sessionRepository.lockExpired(cutoff, properties.cleanupBatchSize());
            if (!expired.isEmpty()) {
                sessionRepository.deleteTenants(expired);
            }
            return expired.size();
        });
        if (deleted != null && deleted > 0) {
            log.info("Deleted {} expired demo tenants", deleted);
        }
    }

    private void insertSession(UUID tenantId, DemoScenario scenario, String token, Instant now, Instant expiresAt) {
        sessionRepository.lockSessionCreation();
        if (sessionRepository.countActive(now) >= properties.maxActiveSessions()) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ErrorCodes.DEMO_LIMIT_REACHED,
                    "Too many demo sessions are active; try again in a few minutes"
            );
        }
        tenantRepository.insertDemo(tenantId, "Demo " + scenario.planName(), hasher.hash(token), now, expiresAt);
        assignPlan(tenantId, scenario, now);
        sessionRepository.insert(tenantId, scenario, now);
    }

    private void assignPlan(UUID tenantId, DemoScenario scenario, Instant now) {
        PlanSnapshot plan = scenario.plan();
        planRepository.insertPlan(
                UUID.randomUUID(),
                scenario.planName(),
                plan.monthlyLimit(),
                plan.rateLimit(),
                plan.rateWindowSeconds()
        );
        UUID planId = planRepository.findPlanIdByName(scenario.planName()).orElseThrow();
        BillingPeriod current = BillingPeriod.containing(now);
        // A session can cross midnight UTC on the last day of a month.
        BillingPeriod next = BillingPeriod.containing(current.end());
        planRepository.insertTenantPlan(tenantId, planId, current.start(), current.end(), plan);
        planRepository.insertTenantPlan(tenantId, planId, next.start(), next.end(), plan);
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public record DemoSession(
            String sessionToken,
            DemoScenario scenario,
            String expiresAt,
            int runsRemaining,
            int defaultRequests,
            int maxRequests,
            int maxUnits
    ) {
    }
}
