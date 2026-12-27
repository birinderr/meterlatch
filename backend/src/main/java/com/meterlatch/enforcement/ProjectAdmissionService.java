package com.meterlatch.enforcement;

import com.meterlatch.admission.AdmissionResult;
import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.admission.RequestFingerprint;
import com.meterlatch.common.ApiError;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.enforcement.EntitlementRepository.MeterLimit;
import com.meterlatch.enforcement.EntitlementResolver.UsageTarget;
import com.meterlatch.enforcement.ProjectDecisionRepository.Reservation;
import com.meterlatch.enforcement.ProjectDecisionRepository.StoredDecision;
import com.meterlatch.integration.IntegrationPrincipal;
import com.meterlatch.ratelimit.RateLimitDecision;
import com.meterlatch.ratelimit.RateLimiterUnavailableException;
import com.meterlatch.ratelimit.RedisRateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Decides whether a customer may use a meter. Order matters: an earlier decision for the same key is
 * returned first, then the short-window rate limit, then the monthly quota in one transaction.
 */
@Service
public class ProjectAdmissionService {

    private static final Logger log = LoggerFactory.getLogger(ProjectAdmissionService.class);
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[\\x21-\\x7E]{8,128}");
    /** The plan can only change between the two steps when a month begins, so one retry is enough. */
    private static final int MAX_ATTEMPTS = 2;

    private final EntitlementResolver entitlements;
    private final ProjectDecisionRepository decisionRepository;
    private final ProjectAdmissionTransaction transaction;
    private final RedisRateLimiter rateLimiter;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ProjectAdmissionService(
            EntitlementResolver entitlements,
            ProjectDecisionRepository decisionRepository,
            ProjectAdmissionTransaction transaction,
            RedisRateLimiter rateLimiter,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.entitlements = entitlements;
        this.decisionRepository = decisionRepository;
        this.transaction = transaction;
        this.rateLimiter = rateLimiter;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public AdmissionResult admit(
            IntegrationPrincipal caller,
            String idempotencyKey,
            ProjectAdmitRequest request,
            String requestId
    ) {
        requireValidKey(idempotencyKey);
        UUID customerId = entitlements.requireCustomer(caller, request.customerId());
        Reservation reservation = new Reservation(
                caller.keyId(),
                idempotencyKey,
                RequestFingerprint.of(request.meterKey(), request.units()),
                request.units()
        );

        Optional<AdmissionResult> earlier = findEarlier(caller.projectId(), customerId, reservation, requestId);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        UsageTarget target = new UsageTarget(
                caller.projectId(), customerId, entitlements.requireMeter(caller.projectId(), request.meterKey()));
        try {
            return decide(target, reservation, request, requestId);
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Admission failed projectId={} requestId={}", caller.projectId(), requestId, ex);
            throw uncertain();
        }
    }

    private AdmissionResult decide(
            UsageTarget target,
            Reservation reservation,
            ProjectAdmitRequest request,
            String requestId
    ) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            MeterLimit limit = entitlements.requireLimit(target, BillingPeriod.containing(clock.instant()));
            RateLimitDecision rate = takeRateLimit(target, limit);
            if (!rate.allowed()) {
                // A twin of this request may have been decided while this one was being counted.
                return findEarlier(target.projectId(), target.customerId(), reservation, requestId)
                        .orElseGet(() -> rateLimited(rate, requestId));
            }
            Optional<ProjectAdmissionTransaction.Outcome> outcome =
                    transaction.run(target, limit.planVersionId(), reservation, request, requestId);
            if (outcome.isPresent()) {
                return outcome.get().fresh() != null
                        ? outcome.get().fresh()
                        : findEarlier(target.projectId(), target.customerId(), reservation, requestId)
                                .orElseThrow(ProjectAdmissionService::uncertain);
            }
        }
        throw uncertain();
    }

    private RateLimitDecision takeRateLimit(UsageTarget target, MeterLimit limit) {
        // The version is part of the bucket, so a new month's plan starts with its own window.
        String bucket = target.customerId() + ":" + target.meterId() + ":" + limit.planVersionId();
        try {
            return rateLimiter.check(
                    target.projectId(), bucket, limit.rateLimitRequests(), limit.rateWindowSeconds());
        } catch (RateLimiterUnavailableException ex) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.DEPENDENCY_UNAVAILABLE,
                    "Rate limiter is unavailable; retry with the same idempotency key"
            );
        }
    }

    private AdmissionResult rateLimited(RateLimitDecision rate, String requestId) {
        return AdmissionResult.rateLimited(new ApiError(
                ErrorCodes.RATE_LIMITED,
                "Too many requests in a short time; try again later",
                requestId,
                RedisRateLimiter.retryAfterSeconds(rate.resetAtEpochSeconds(), clock.instant()),
                RedisRateLimiter.resetAtIso(rate.resetAtEpochSeconds())
        ));
    }

    /** The original answer for this key, even if the plan or project key has changed since. */
    private Optional<AdmissionResult> findEarlier(
            UUID projectId, UUID customerId, Reservation reservation, String requestId
    ) {
        return decisionRepository.find(projectId, customerId, reservation.idempotencyKey())
                .map(stored -> replay(stored, reservation.fingerprint(), requestId));
    }

    private AdmissionResult replay(StoredDecision stored, String fingerprint, String requestId) {
        if (!stored.fingerprint().equals(fingerprint)) {
            throw ApiException.conflict(
                    ErrorCodes.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key was already used with a different meter or number of units"
            );
        }
        if (stored.accepted()) {
            ProjectAdmitResponse receipt = objectMapper.readValue(stored.responseBody(), ProjectAdmitResponse.class);
            return new AdmissionResult(HttpStatus.OK, receipt, true, null);
        }
        ApiError refusal = objectMapper.readValue(stored.responseBody(), ApiError.class);
        return AdmissionResult.quotaExceeded(new ApiError(
                refusal.code(), refusal.message(), requestId, refusal.retryAfterSeconds(), refusal.resetAt()), true);
    }

    private static void requireValidKey(String idempotencyKey) {
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw ApiException.invalid("Idempotency-Key must be 8 to 128 visible characters without spaces");
        }
    }

    private static ApiException uncertain() {
        return new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                ErrorCodes.DEPENDENCY_UNAVAILABLE,
                "Admission result is uncertain; retry with the same idempotency key"
        );
    }
}
