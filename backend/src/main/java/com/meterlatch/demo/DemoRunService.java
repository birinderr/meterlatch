package com.meterlatch.demo;

import com.meterlatch.admission.auth.TenantPrincipal;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.demo.DemoRunExecutor.Observation;
import com.meterlatch.outbox.OutboxRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;

@Service
@DemoEnabled
public class DemoRunService {

    private final DemoProperties properties;
    private final DemoBudget budget;
    private final DemoSessionRepository sessionRepository;
    private final DemoRunExecutor runExecutor;
    private final OutboxRepository outboxRepository;
    private final Clock clock;
    private final Semaphore runSlots;

    public DemoRunService(
            DemoProperties properties,
            DemoBudget budget,
            DemoSessionRepository sessionRepository,
            DemoRunExecutor runExecutor,
            OutboxRepository outboxRepository,
            Clock clock
    ) {
        this.properties = properties;
        this.budget = budget;
        this.sessionRepository = sessionRepository;
        this.runExecutor = runExecutor;
        this.outboxRepository = outboxRepository;
        this.clock = clock;
        this.runSlots = new Semaphore(properties.maxConcurrentRuns());
    }

    public RunResult run(TenantPrincipal tenant, Integer requestedCount, Integer requestedUnits) {
        DemoScenario scenario = session(tenant).scenario();
        int requests = bounded("requests", requestedCount, scenario.defaultRequests(), scenario.maxRequests());
        int units = bounded("units", requestedUnits, 1, scenario.maxUnits());
        if (!runSlots.tryAcquire()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.DEMO_LIMIT_REACHED,
                    "Other demo runs are in progress; try again in a few seconds"
            );
        }
        try {
            return runClaimed(tenant, scenario, requests, units);
        } finally {
            runSlots.release();
        }
    }

    public ReleaseResult release(TenantPrincipal tenant, UUID eventId) {
        if (!outboxRepository.existsForTenant(tenant.tenantId(), eventId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND, "Event was not found for this session");
        }
        boolean released = outboxRepository.releaseDeferred(tenant.tenantId(), eventId, clock.instant());
        return new ReleaseResult(eventId.toString(), released ? "RELEASED" : "ALREADY_RELEASED");
    }

    private RunResult runClaimed(TenantPrincipal tenant, DemoScenario scenario, int requests, int units) {
        UUID runToken = UUID.randomUUID();
        Instant startedAt = clock.instant();
        Instant leaseUntil = startedAt.plusSeconds(properties.runLeaseSeconds());
        if (!sessionRepository.claimRun(
                tenant.tenantId(), runToken, properties.maxRunsPerSession(), startedAt, leaseUntil
        )) {
            throw claimRefused(tenant);
        }
        boolean refund = true;
        try {
            budget.takeRun();
            refund = false;
            List<Observation> observations = runExecutor.execute(tenant, scenario, requests, units);
            return RunResult.of(
                    runToken,
                    scenario,
                    startedAt,
                    Duration.between(startedAt, clock.instant()).toMillis(),
                    requests,
                    properties.maxRunsPerSession() - session(tenant).runsUsed(),
                    observations
            );
        } finally {
            sessionRepository.finishRun(tenant.tenantId(), runToken, refund);
        }
    }

    private ApiException claimRefused(TenantPrincipal tenant) {
        if (session(tenant).runsUsed() >= properties.maxRunsPerSession()) {
            return new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ErrorCodes.DEMO_LIMIT_REACHED,
                    "This session has used all of its runs; start a new session"
            );
        }
        return new ApiException(
                HttpStatus.CONFLICT,
                ErrorCodes.RUN_IN_PROGRESS,
                "A run is already in progress for this session"
        );
    }

    private DemoSessionRepository.SessionRow session(TenantPrincipal tenant) {
        return sessionRepository.find(tenant.tenantId()).orElseThrow(() -> new ApiException(
                HttpStatus.NOT_FOUND,
                ErrorCodes.NOT_FOUND,
                "Demo session was not found"
        ));
    }

    private static int bounded(String field, Integer value, int defaultValue, int max) {
        int resolved = value == null ? defaultValue : value;
        if (resolved < 1 || resolved > max) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ErrorCodes.INVALID_REQUEST,
                    field + " must be between 1 and " + max + " for this scenario"
            );
        }
        return resolved;
    }

    public record ReleaseResult(String eventId, String status) {
    }

    public record RunResult(
            String runId,
            DemoScenario scenario,
            String startedAt,
            long durationMs,
            int requested,
            int runsRemaining,
            int accepted,
            int replayed,
            int quotaRejected,
            int rateLimited,
            int conflicts,
            int failed,
            List<Observation> observations
    ) {
        static RunResult of(
                UUID runId,
                DemoScenario scenario,
                Instant startedAt,
                long durationMs,
                int requested,
                int runsRemaining,
                List<Observation> observations
        ) {
            int replayed = (int) observations.stream().filter(Observation::replayed).count();
            int accepted = count(observations, "ACCEPTED");
            int quotaRejected = count(observations, ErrorCodes.QUOTA_EXCEEDED);
            int rateLimited = count(observations, ErrorCodes.RATE_LIMITED);
            int conflicts = count(observations, ErrorCodes.IDEMPOTENCY_CONFLICT);
            return new RunResult(
                    runId.toString(),
                    scenario,
                    startedAt.toString(),
                    durationMs,
                    requested,
                    runsRemaining,
                    accepted,
                    replayed,
                    quotaRejected,
                    rateLimited,
                    conflicts,
                    observations.size() - replayed - accepted - quotaRejected - rateLimited - conflicts,
                    observations
            );
        }

        /** Replays are counted separately because they do not add usage. */
        private static int count(List<Observation> observations, String code) {
            return (int) observations.stream()
                    .filter(observation -> !observation.replayed() && code.equals(observation.code()))
                    .count();
        }
    }
}
