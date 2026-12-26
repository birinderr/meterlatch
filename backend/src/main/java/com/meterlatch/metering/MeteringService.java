package com.meterlatch.metering;

import com.meterlatch.outbox.UsageAcceptedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
public class MeteringService {

    private static final Logger log = LoggerFactory.getLogger(MeteringService.class);

    private final UsageLedgerRepository ledgerRepository;
    private final UsageProjectionRepository projectionRepository;
    private final MeteringCommitGuard commitGuard;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public MeteringService(
            UsageLedgerRepository ledgerRepository,
            UsageProjectionRepository projectionRepository,
            MeteringCommitGuard commitGuard,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.ledgerRepository = ledgerRepository;
        this.projectionRepository = projectionRepository;
        this.commitGuard = commitGuard;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public void apply(UsageAcceptedEvent event) {
        transactionTemplate.executeWithoutResult(status -> applyInTransaction(event));
    }

    private void applyInTransaction(UsageAcceptedEvent event) {
        UUID eventId = UUID.fromString(event.eventId());
        UUID tenantId = UUID.fromString(event.tenantId());
        Instant periodStart = Instant.parse(event.periodStart());
        Instant acceptedAt = Instant.parse(event.acceptedAt());
        Instant processedAt = clock.instant();

        if (!tenantAcceptsEvents(tenantId, eventId, processedAt)) {
            return;
        }
        boolean inserted = ledgerRepository.insertIfAbsent(
                eventId,
                tenantId,
                event.feature(),
                periodStart,
                event.units(),
                acceptedAt,
                processedAt
        );
        if (!inserted) {
            projectionRepository.recordDuplicate(tenantId, event.feature(), periodStart);
            log.info("Duplicate usage event ignored eventId={}", eventId);
            return;
        }
        commitGuard.afterLedgerInserted();
        projectionRepository.increment(tenantId, event.feature(), periodStart, event.units(), processedAt);
        log.info("Projected usage eventId={} units={}", eventId, event.units());
    }

    /** Late events must not add rows to an expired demo tenant or recreate a deleted one. */
    private boolean tenantAcceptsEvents(UUID tenantId, UUID eventId, Instant now) {
        UsageLedgerRepository.TenantLifetime tenant = ledgerRepository.lockTenant(tenantId)
                .orElseThrow(() -> new InvalidUsageEventException("Usage event tenant does not exist"));
        if (tenant.expired(now)) {
            log.info("Ignored late usage event for expired demo tenantId={} eventId={}", tenantId, eventId);
            return false;
        }
        return true;
    }
}
