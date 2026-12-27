package com.meterlatch.enforcement;

import com.meterlatch.admission.AdmissionCommitGuard;
import com.meterlatch.admission.AdmissionResult;
import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.common.ApiError;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.MeterLatchProperties;
import com.meterlatch.enforcement.EntitlementRepository.MeterLimit;
import com.meterlatch.enforcement.EntitlementResolver.UsageTarget;
import com.meterlatch.enforcement.ProjectDecisionRepository.Reservation;
import com.meterlatch.enforcement.ProjectQuotaRepository.Bucket;
import com.meterlatch.outbox.OutboxRepository;
import com.meterlatch.outbox.ProjectUsageEvent;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

/** Quota, receipt and outgoing event commit together or not at all. */
@Component
public class ProjectAdmissionTransaction {

    private final MeterLatchProperties properties;
    private final EntitlementResolver entitlements;
    private final ProjectDecisionRepository decisionRepository;
    private final ProjectQuotaRepository quotaRepository;
    private final OutboxRepository outboxRepository;
    private final AdmissionCommitGuard commitGuard;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ProjectAdmissionTransaction(
            MeterLatchProperties properties,
            EntitlementResolver entitlements,
            ProjectDecisionRepository decisionRepository,
            ProjectQuotaRepository quotaRepository,
            OutboxRepository outboxRepository,
            AdmissionCommitGuard commitGuard,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.properties = properties;
        this.entitlements = entitlements;
        this.decisionRepository = decisionRepository;
        this.quotaRepository = quotaRepository;
        this.outboxRepository = outboxRepository;
        this.commitGuard = commitGuard;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Returns empty, having changed nothing, when a new month brought a different plan after the rate
     * limit was checked against {@code rateLimitedVersionId}. The caller then starts again.
     */
    @Transactional
    public Optional<Outcome> run(
            UsageTarget target,
            UUID rateLimitedVersionId,
            Reservation reservation,
            ProjectAdmitRequest request,
            String requestId
    ) {
        // Lock first, then read the clock, so the month and the plan are chosen together.
        entitlements.lockCustomer(target);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        BillingPeriod period = BillingPeriod.containing(now);
        MeterLimit limit = entitlements.requireLimit(target, period);
        if (!limit.planVersionId().equals(rateLimitedVersionId)) {
            return Optional.empty();
        }

        UUID decisionId = UUID.randomUUID();
        if (!decisionRepository.reserve(decisionId, target, reservation, period, now)) {
            return Optional.of(Outcome.DECIDED_ELSEWHERE);
        }
        quotaRepository.openBucket(target, period, limit, now);
        Optional<Bucket> consumed =
                quotaRepository.consumeIfAvailable(target, period.start(), reservation.units(), now);
        if (consumed.isEmpty()) {
            return Optional.of(new Outcome(refuse(decisionId, period, requestId, now)));
        }
        commitGuard.afterQuotaReserved();
        return Optional.of(new Outcome(accept(decisionId, target, request, period, consumed.get(), now)));
    }

    private AdmissionResult accept(
            UUID decisionId,
            UsageTarget target,
            ProjectAdmitRequest request,
            BillingPeriod period,
            Bucket bucket,
            Instant now
    ) {
        UUID eventId = UUID.randomUUID();
        ProjectAdmitResponse receipt = new ProjectAdmitResponse(
                "ACCEPTED",
                decisionId.toString(),
                eventId.toString(),
                request.customerId(),
                request.meterKey(),
                request.units(),
                bucket.quotaLimit(),
                bucket.usedUnits(),
                bucket.remaining(),
                period.start().toString(),
                period.end().toString()
        );
        decisionRepository.complete(decisionId, "ACCEPTED", objectMapper.writeValueAsString(receipt), eventId);

        ProjectUsageEvent event = new ProjectUsageEvent(
                ProjectUsageEvent.SCHEMA_VERSION,
                eventId,
                ProjectUsageEvent.TYPE,
                target.projectId(),
                target.customerId(),
                target.meterId(),
                bucket.planVersionId(),
                period.start(),
                bucket.quotaLimit(),
                request.units(),
                now
        );
        outboxRepository.insertPendingForProject(
                UUID.randomUUID(),
                eventId,
                target.projectId(),
                properties.outbox().topic(),
                target.projectId() + ":" + target.customerId(),
                objectMapper.writeValueAsString(event),
                now
        );
        return new AdmissionResult(HttpStatus.OK, receipt, false, null);
    }

    private AdmissionResult refuse(UUID decisionId, BillingPeriod period, String requestId, Instant now) {
        ApiError error = new ApiError(
                ErrorCodes.QUOTA_EXCEEDED,
                "Monthly quota reached",
                requestId,
                (int) Math.max(1, Duration.between(now, period.end()).toSeconds()),
                period.end().toString()
        );
        decisionRepository.complete(decisionId, "QUOTA_EXCEEDED", objectMapper.writeValueAsString(error), null);
        return AdmissionResult.quotaExceeded(error, false);
    }

    /** {@code fresh} is null when another request with the same key was decided first. */
    public record Outcome(AdmissionResult fresh) {
        static final Outcome DECIDED_ELSEWHERE = new Outcome(null);
    }
}
