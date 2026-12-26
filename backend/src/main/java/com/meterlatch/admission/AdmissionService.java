package com.meterlatch.admission;

import com.meterlatch.admission.auth.TenantPrincipal;
import com.meterlatch.common.ApiError;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.MeterLatchProperties;
import com.meterlatch.outbox.OutboxRepository;
import com.meterlatch.outbox.UsageAcceptedEvent;
import com.meterlatch.ratelimit.RateLimitDecision;
import com.meterlatch.ratelimit.RateLimiterUnavailableException;
import com.meterlatch.ratelimit.RedisRateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

@Service
public class AdmissionService {

    private static final Logger log = LoggerFactory.getLogger(AdmissionService.class);

    private final MeterLatchProperties properties;
    private final DecisionRepository decisionRepository;
    private final PlanRepository planRepository;
    private final QuotaRepository quotaRepository;
    private final OutboxRepository outboxRepository;
    private final RedisRateLimiter rateLimiter;
    private final AdmissionCommitGuard commitGuard;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AdmissionService(
            MeterLatchProperties properties,
            DecisionRepository decisionRepository,
            PlanRepository planRepository,
            QuotaRepository quotaRepository,
            OutboxRepository outboxRepository,
            RedisRateLimiter rateLimiter,
            AdmissionCommitGuard commitGuard,
            PlatformTransactionManager transactionManager,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.properties = properties;
        this.decisionRepository = decisionRepository;
        this.planRepository = planRepository;
        this.quotaRepository = quotaRepository;
        this.outboxRepository = outboxRepository;
        this.rateLimiter = rateLimiter;
        this.commitGuard = commitGuard;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public AdmissionResult admit(TenantPrincipal tenant, String idempotencyKey, AdmitRequest request, String requestId) {
        return admit(tenant, idempotencyKey, request, requestId, Duration.ZERO);
    }

    /** A positive {@code publishDelay} holds the event in the outbox; the quota decision is unaffected. */
    public AdmissionResult admit(
            TenantPrincipal tenant,
            String idempotencyKey,
            AdmitRequest request,
            String requestId,
            Duration publishDelay
    ) {
        validate(idempotencyKey, request);
        String fingerprint = RequestFingerprint.of(request.feature(), request.units());

        Optional<DecisionRecord> existing = decisionRepository.findByTenantAndKey(tenant.tenantId(), idempotencyKey);
        if (existing.isPresent() && existing.get().committed()) {
            return replayOrConflict(existing.get(), fingerprint, requestId);
        }

        AdmissionResult rateLimited = enforceRateLimit(tenant, idempotencyKey, request, fingerprint, requestId);
        if (rateLimited != null) {
            return rateLimited;
        }

        try {
            AdmissionResult committed = transactionTemplate.execute(status ->
                    admitInTransaction(tenant, idempotencyKey, request, fingerprint, requestId, publishDelay)
            );
            if (committed == null) {
                throw uncertain();
            }
            return committed;
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Admission transaction failed tenantId={}", tenant.tenantId(), ex);
            throw uncertain();
        }
    }

    private AdmissionResult enforceRateLimit(
            TenantPrincipal tenant,
            String idempotencyKey,
            AdmitRequest request,
            String fingerprint,
            String requestId
    ) {
        BillingPeriod period = BillingPeriod.containing(clock.instant());
        PlanSnapshot plan = resolvePlan(tenant.tenantId(), period);
        RateLimitDecision decision;
        try {
            decision = rateLimiter.check(
                    tenant.tenantId(),
                    request.feature(),
                    plan.rateLimit(),
                    plan.rateWindowSeconds()
            );
        } catch (RateLimiterUnavailableException ex) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.DEPENDENCY_UNAVAILABLE,
                    "Rate limiter is unavailable; retry with the same idempotency key"
            );
        }
        if (decision.allowed()) {
            return null;
        }

        Optional<DecisionRecord> raced = decisionRepository.findByTenantAndKey(tenant.tenantId(), idempotencyKey);
        if (raced.isPresent() && raced.get().committed()) {
            return replayOrConflict(raced.get(), fingerprint, requestId);
        }

        Instant now = clock.instant();
        int retryAfter = RedisRateLimiter.retryAfterSeconds(decision.resetAtEpochSeconds(), now);
        ApiError error = new ApiError(
                ErrorCodes.RATE_LIMITED,
                "Rate limit exceeded",
                requestId,
                retryAfter,
                RedisRateLimiter.resetAtIso(decision.resetAtEpochSeconds())
        );
        log.info("Rate limited tenantId={} feature={}", tenant.tenantId(), request.feature());
        return AdmissionResult.rateLimited(error);
    }

    private AdmissionResult admitInTransaction(
            TenantPrincipal tenant,
            String idempotencyKey,
            AdmitRequest request,
            String fingerprint,
            String requestId,
            Duration publishDelay
    ) {
        // PostgreSQL keeps microseconds; truncating lets a replay rebuild acceptedAt exactly.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        BillingPeriod period = BillingPeriod.containing(now);
        UUID decisionId = UUID.randomUUID();

        boolean inserted = decisionRepository.insertPlaceholder(
                decisionId,
                tenant.tenantId(),
                idempotencyKey,
                fingerprint,
                request.feature(),
                request.units(),
                period.start(),
                period.end(),
                now
        );
        if (!inserted) {
            DecisionRecord raced = decisionRepository.findByTenantAndKey(tenant.tenantId(), idempotencyKey)
                    .orElseThrow(this::uncertain);
            if (!raced.committed()) {
                throw uncertain();
            }
            return replayOrConflict(raced, fingerprint, requestId);
        }

        PlanSnapshot plan = resolvePlan(tenant.tenantId(), period);
        quotaRepository.insertBucketIfAbsent(
                tenant.tenantId(),
                request.feature(),
                period.start(),
                period.end(),
                plan.monthlyLimit(),
                now
        );

        Optional<QuotaBucket> consumed = quotaRepository.consumeIfAvailable(
                tenant.tenantId(),
                request.feature(),
                period.start(),
                request.units(),
                now
        );
        if (consumed.isEmpty()) {
            return rejectQuota(tenant, decisionId, request, period, requestId, now);
        }

        commitGuard.afterQuotaReserved();
        return accept(tenant, decisionId, request, period, consumed.get(), now, publishDelay);
    }

    private AdmissionResult accept(
            TenantPrincipal tenant,
            UUID decisionId,
            AdmitRequest request,
            BillingPeriod period,
            QuotaBucket bucket,
            Instant now,
            Duration publishDelay
    ) {
        UUID eventId = UUID.randomUUID();
        AdmitResponse response = new AdmitResponse(
                "ACCEPTED",
                eventId.toString(),
                request.feature(),
                request.units(),
                bucket.quotaLimit(),
                bucket.usedUnits(),
                bucket.quotaLimit() - bucket.usedUnits(),
                period.start().toString(),
                bucket.periodEnd().toString()
        );
        String responseJson = writeJson(response);
        decisionRepository.finalizeAccepted(decisionId, eventId, responseJson);

        UsageAcceptedEvent event = new UsageAcceptedEvent(
                UsageAcceptedEvent.SCHEMA_VERSION,
                eventId.toString(),
                UsageAcceptedEvent.TYPE,
                tenant.tenantId().toString(),
                request.feature(),
                request.units(),
                period.start().toString(),
                now.toString()
        );
        outboxRepository.insertPending(
                UUID.randomUUID(),
                eventId,
                tenant.tenantId(),
                properties.outbox().topic(),
                tenant.tenantId().toString(),
                writeJson(event),
                now,
                now.plus(publishDelay)
        );
        log.info("Accepted usage tenantId={} eventId={} units={}", tenant.tenantId(), eventId, request.units());
        return AdmissionResult.accepted(response, false);
    }

    private AdmissionResult rejectQuota(
            TenantPrincipal tenant,
            UUID decisionId,
            AdmitRequest request,
            BillingPeriod period,
            String requestId,
            Instant now
    ) {
        Optional<QuotaBucket> bucket = quotaRepository.find(tenant.tenantId(), request.feature(), period.start());
        if (bucket.isEmpty()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.DEPENDENCY_UNAVAILABLE,
                    "Quota bucket is not configured for this tenant and period"
            );
        }
        int retryAfter = Math.max(1, (int) Duration.between(now, period.end()).toSeconds());
        ApiError error = new ApiError(
                ErrorCodes.QUOTA_EXCEEDED,
                "Monthly quota exceeded",
                requestId,
                retryAfter,
                period.end().toString()
        );
        decisionRepository.finalizeQuotaExceeded(decisionId, writeJson(error));
        log.info("Rejected usage for quota tenantId={} units={}", tenant.tenantId(), request.units());
        return AdmissionResult.quotaExceeded(error, false);
    }

    private PlanSnapshot resolvePlan(UUID tenantId, BillingPeriod period) {
        return planRepository.findActivePlan(tenantId, period.start())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        ErrorCodes.DEPENDENCY_UNAVAILABLE,
                        "No plan is configured for the current billing period"
                ));
    }

    private AdmissionResult replayOrConflict(DecisionRecord decision, String fingerprint, String requestId) {
        if (!decision.requestFingerprint().equals(fingerprint)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ErrorCodes.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key was already used with a different request"
            );
        }
        if ("ACCEPTED".equals(decision.status())) {
            return AdmissionResult.accepted(readJson(decision.responseBody(), AdmitResponse.class), true);
        }
        ApiError stored = readJson(decision.responseBody(), ApiError.class);
        ApiError replayed = new ApiError(
                stored.code(),
                stored.message(),
                requestId,
                stored.retryAfterSeconds(),
                stored.resetAt()
        );
        return AdmissionResult.quotaExceeded(replayed, true);
    }

    private void validate(String idempotencyKey, AdmitRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw invalid("Idempotency-Key is required");
        }
        int keyLength = idempotencyKey.trim().length();
        if (keyLength < properties.minIdempotencyKeyLength() || keyLength > properties.maxIdempotencyKeyLength()) {
            throw invalid("Idempotency-Key length is invalid");
        }
        if (!properties.feature().equals(request.feature())) {
            throw invalid("Unsupported feature");
        }
        if (request.units() < properties.minUnits() || request.units() > properties.maxUnits()) {
            throw invalid("units must be between 1 and 100");
        }
    }

    private ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_REQUEST, message);
    }

    private ApiException uncertain() {
        return new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                ErrorCodes.DEPENDENCY_UNAVAILABLE,
                "Admission result is uncertain; retry with the same idempotency key"
        );
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize admission payload", ex);
        }
    }

    private <T> T readJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize stored decision", ex);
        }
    }
}
