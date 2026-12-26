package com.meterlatch.admission;

import com.meterlatch.admission.auth.TenantPrincipal;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.MeterLatchProperties;
import com.meterlatch.common.PageResponse;
import com.meterlatch.metering.UsageProjectionRepository;
import com.meterlatch.reconciliation.ReconciliationService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
public class UsageQueryService {

    private final MeterLatchProperties properties;
    private final PlanRepository planRepository;
    private final QuotaRepository quotaRepository;
    private final UsageQueryRepository queryRepository;
    private final UsageProjectionRepository projectionRepository;
    private final ReconciliationService reconciliationService;
    private final Clock clock;

    public UsageQueryService(
            MeterLatchProperties properties,
            PlanRepository planRepository,
            QuotaRepository quotaRepository,
            UsageQueryRepository queryRepository,
            UsageProjectionRepository projectionRepository,
            ReconciliationService reconciliationService,
            Clock clock
    ) {
        this.properties = properties;
        this.planRepository = planRepository;
        this.quotaRepository = quotaRepository;
        this.queryRepository = queryRepository;
        this.projectionRepository = projectionRepository;
        this.reconciliationService = reconciliationService;
        this.clock = clock;
    }

    public UsageSummary summary(TenantPrincipal tenant, String period) {
        BillingPeriod billingPeriod = PeriodParser.resolve(period, clock);
        PlanSnapshot plan = planRepository.findActivePlan(tenant.tenantId(), billingPeriod.start())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        ErrorCodes.DEPENDENCY_UNAVAILABLE,
                        "No plan is configured for the requested billing period"
                ));
        int acceptedUnits = quotaRepository.find(tenant.tenantId(), properties.feature(), billingPeriod.start())
                .map(QuotaBucket::usedUnits)
                .orElse(0);
        int projectedUnits = projectionRepository.find(tenant.tenantId(), properties.feature(), billingPeriod.start())
                .map(UsageProjectionRepository.ProjectionRow::totalUnits)
                .orElse(0);
        int pendingUnits = acceptedUnits - projectedUnits;
        return new UsageSummary(
                properties.feature(),
                billingPeriod.yearMonth(),
                plan.monthlyLimit(),
                acceptedUnits,
                plan.monthlyLimit() - acceptedUnits,
                projectedUnits,
                pendingUnits,
                new RatePolicy(plan.rateLimit(), plan.rateWindowSeconds()),
                billingPeriod.start().toString(),
                billingPeriod.end().toString(),
                reconciliationService.snapshot(tenant, billingPeriod.yearMonth()).status()
        );
    }

    public PageResponse<DecisionItem> decisions(TenantPrincipal tenant, int page, int size) {
        Page pageRequest = page(page, size);
        List<DecisionItem> items = queryRepository.listDecisions(tenant.tenantId(), pageRequest.size(), pageRequest.offset())
                .stream()
                .map(row -> new DecisionItem(
                        row.id().toString(),
                        row.idempotencyKey(),
                        row.feature(),
                        row.units(),
                        row.status(),
                        row.httpStatus(),
                        row.eventId() == null ? null : row.eventId().toString(),
                        row.createdAt().toString(),
                        row.periodStart().toString(),
                        row.periodEnd().toString()
                ))
                .toList();
        return new PageResponse<>(items, pageRequest.page(), pageRequest.size(), queryRepository.countDecisions(tenant.tenantId()));
    }

    public PageResponse<EventItem> events(TenantPrincipal tenant, int page, int size) {
        Page pageRequest = page(page, size);
        Instant now = clock.instant();
        List<EventItem> items = queryRepository.listEvents(tenant.tenantId(), pageRequest.size(), pageRequest.offset())
                .stream()
                .map(row -> new EventItem(
                        row.eventId().toString(),
                        row.feature(),
                        row.units(),
                        derivedStatus(row, now),
                        row.attempts() == null ? 0 : row.attempts(),
                        row.acceptedAt().toString(),
                        row.publishedAt() == null ? null : row.publishedAt().toString(),
                        row.processedAt() == null ? null : row.processedAt().toString()
                ))
                .toList();
        return new PageResponse<>(items, pageRequest.page(), pageRequest.size(), queryRepository.countAcceptedEvents(tenant.tenantId()));
    }

    private String derivedStatus(UsageQueryRepository.EventView row, Instant now) {
        if (row.processedAt() != null) {
            return "PROCESSED";
        }
        Instant created = row.outboxCreatedAt() == null ? row.acceptedAt() : row.outboxCreatedAt();
        boolean overdue = Duration.between(created, now).getSeconds() > properties.reconciliation().graceSeconds();
        if (overdue) {
            return "OVERDUE";
        }
        if ("PUBLISHED".equals(row.outboxState())) {
            return "PUBLISHED";
        }
        return "PENDING";
    }

    private Page page(int page, int size) {
        int max = properties.reconciliation().maxPageSize();
        if (page < 0 || size < 1 || size > max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_REQUEST, "page or size is invalid");
        }
        return new Page(page, size, (long) page * size);
    }

    public record UsageSummary(
            String feature,
            String period,
            int quotaLimit,
            int acceptedUnits,
            int remainingUnits,
            int projectedUnits,
            int pendingUnits,
            RatePolicy rateLimit,
            String periodStart,
            String periodEnd,
            String reconciliationStatus
    ) {
    }

    public record RatePolicy(int requests, int windowSeconds) {
    }

    public record DecisionItem(
            String decisionId,
            String idempotencyKey,
            String feature,
            int units,
            String status,
            Integer httpStatus,
            String eventId,
            String createdAt,
            String periodStart,
            String periodEnd
    ) {
    }

    public record EventItem(
            String eventId,
            String feature,
            int units,
            String status,
            int attempts,
            String acceptedAt,
            String publishedAt,
            String processedAt
    ) {
    }

    private record Page(int page, int size, long offset) {
    }
}
