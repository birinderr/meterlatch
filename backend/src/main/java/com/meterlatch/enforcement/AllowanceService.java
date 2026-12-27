package com.meterlatch.enforcement;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.enforcement.EntitlementRepository.MeterLimit;
import com.meterlatch.enforcement.EntitlementResolver.UsageTarget;
import com.meterlatch.enforcement.ProjectQuotaRepository.Bucket;
import com.meterlatch.integration.IntegrationPrincipal;
import com.meterlatch.metering.ProjectUsageRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/** Reads a customer's current allowance. It may be out of date as soon as it is returned. */
@Service
public class AllowanceService {

    private final EntitlementResolver entitlements;
    private final ProjectQuotaRepository quotaRepository;
    private final ProjectUsageRepository usageRepository;
    private final Clock clock;

    public AllowanceService(
            EntitlementResolver entitlements,
            ProjectQuotaRepository quotaRepository,
            ProjectUsageRepository usageRepository,
            Clock clock
    ) {
        this.entitlements = entitlements;
        this.quotaRepository = quotaRepository;
        this.usageRepository = usageRepository;
        this.clock = clock;
    }

    public Allowance get(IntegrationPrincipal caller, String externalId, String meterKey) {
        UUID customerId = entitlements.requireCustomer(caller, externalId);
        UsageTarget target = new UsageTarget(
                caller.projectId(), customerId, entitlements.requireMeter(caller.projectId(), meterKey));
        BillingPeriod period = BillingPeriod.containing(clock.instant());
        MeterLimit limit = entitlements.requireLimit(target, period);
        Bucket bucket = quotaRepository.find(target, period.start())
                .orElseGet(() -> new Bucket(limit.planVersionId(), limit.monthlyQuota(), 0));
        return new Allowance(
                externalId,
                meterKey,
                bucket.quotaLimit(),
                bucket.usedUnits(),
                bucket.remaining(),
                usageRepository.projectedUnits(target.projectId(), customerId, target.meterId(), period.start()),
                period.start(),
                period.end()
        );
    }

    /** {@code usedUnits} is exact. {@code projectedUnits} arrives through Kafka and can lag behind it. */
    public record Allowance(
            String customerId,
            String meterKey,
            long quotaLimit,
            long usedUnits,
            long remainingUnits,
            long projectedUnits,
            Instant periodStart,
            Instant periodEnd
    ) {
    }
}
