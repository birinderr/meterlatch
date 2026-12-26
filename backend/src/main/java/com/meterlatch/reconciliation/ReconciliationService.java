package com.meterlatch.reconciliation;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.admission.PeriodParser;
import com.meterlatch.admission.auth.TenantPrincipal;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.MeterLatchProperties;
import com.meterlatch.outbox.OutboxRelayRepository;
import com.meterlatch.outbox.OutboxRepository;
import com.meterlatch.outbox.UsageAcceptedEvent;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ReconciliationService {

    private final MeterLatchProperties properties;
    private final ReconciliationRepository reconciliationRepository;
    private final OutboxRepository outboxRepository;
    private final OutboxRelayRepository outboxRelayRepository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate readSnapshot;
    private final TransactionTemplate writeTransaction;
    private final Clock clock;

    public ReconciliationService(
            MeterLatchProperties properties,
            ReconciliationRepository reconciliationRepository,
            OutboxRepository outboxRepository,
            OutboxRelayRepository outboxRelayRepository,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.properties = properties;
        this.reconciliationRepository = reconciliationRepository;
        this.outboxRepository = outboxRepository;
        this.outboxRelayRepository = outboxRelayRepository;
        this.objectMapper = objectMapper;
        this.readSnapshot = new TransactionTemplate(transactionManager);
        this.readSnapshot.setReadOnly(true);
        this.readSnapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.writeTransaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public ReconciliationSnapshot snapshot(TenantPrincipal tenant, String period) {
        BillingPeriod billingPeriod = PeriodParser.resolve(period, clock);
        return readSnapshot.execute(status -> buildSnapshot(tenant.tenantId(), billingPeriod));
    }

    public ReplayResult replay(TenantPrincipal tenant, UUID eventId) {
        return writeTransaction.execute(status -> replayInTransaction(tenant, eventId));
    }

    private ReconciliationSnapshot buildSnapshot(UUID tenantId, BillingPeriod period) {
        String feature = properties.feature();
        Instant now = clock.instant();
        int quotaUsed = reconciliationRepository.quotaUsed(tenantId, feature, period.start());
        int acceptedUnits = reconciliationRepository.acceptedDecisionUnits(tenantId, feature, period.start());
        ReconciliationRepository.LedgerTotals ledger = reconciliationRepository.ledgerTotals(tenantId, feature, period.start());
        ReconciliationRepository.ProjectionTotals projection =
                reconciliationRepository.projectionTotals(tenantId, feature, period.start());
        List<MissingEventView> missing = reconciliationRepository.missingEvents(tenantId, feature, period.start())
                .stream()
                .map(event -> toMissingView(event, now))
                .toList();

        String status = "IN_SYNC";
        if (quotaUsed != acceptedUnits || ledger.units() != projection.units() || ledger.events() != projection.events()) {
            status = "MISMATCH";
        } else if (!missing.isEmpty()) {
            status = "PENDING";
        }

        return new ReconciliationSnapshot(
                feature,
                period.yearMonth(),
                quotaUsed,
                acceptedUnits,
                ledger.units(),
                ledger.events(),
                projection.units(),
                projection.events(),
                projection.duplicates(),
                missing,
                status,
                now.toString(),
                properties.reconciliation().graceSeconds()
        );
    }

    private ReplayResult replayInTransaction(TenantPrincipal tenant, UUID eventId) {
        ReconciliationRepository.AcceptedReceipt receipt = reconciliationRepository
                .findAcceptedReceipt(tenant.tenantId(), eventId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        ErrorCodes.NOT_FOUND,
                        "Accepted event was not found for this tenant"
                ));
        if (reconciliationRepository.ledgerContains(eventId)) {
            return new ReplayResult("NO_OP", eventId.toString(), "Event is already present in the usage ledger");
        }
        if (outboxRelayRepository.hasActivePublication(eventId)) {
            return new ReplayResult("ENQUEUED", eventId.toString(), "A publication for this event is already pending");
        }

        Instant now = clock.instant();
        UsageAcceptedEvent event = new UsageAcceptedEvent(
                UsageAcceptedEvent.SCHEMA_VERSION,
                receipt.eventId().toString(),
                UsageAcceptedEvent.TYPE,
                receipt.tenantId().toString(),
                receipt.feature(),
                receipt.units(),
                receipt.periodStart().toString(),
                receipt.acceptedAt().toString()
        );
        outboxRepository.insertPending(
                UUID.randomUUID(),
                receipt.eventId(),
                receipt.tenantId(),
                properties.outbox().topic(),
                receipt.tenantId().toString(),
                writeJson(event),
                now
        );
        reconciliationRepository.insertReplayAudit(
                receipt.tenantId(),
                receipt.feature(),
                receipt.periodStart(),
                receipt.eventId(),
                now
        );
        return new ReplayResult("ENQUEUED", eventId.toString(), "Replay publication enqueued from the original receipt");
    }

    private MissingEventView toMissingView(ReconciliationRepository.MissingEvent event, Instant now) {
        long ageSeconds = Math.max(0, Duration.between(event.acceptedAt(), now).getSeconds());
        boolean overdue = ageSeconds > properties.reconciliation().graceSeconds();
        return new MissingEventView(
                event.eventId().toString(),
                event.units(),
                event.acceptedAt().toString(),
                ageSeconds,
                event.outboxState(),
                overdue
        );
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize replay payload", ex);
        }
    }

    public record ReconciliationSnapshot(
            String feature,
            String period,
            int quotaUsedUnits,
            int acceptedDecisionUnits,
            int ledgerUnits,
            int ledgerEvents,
            int projectedUnits,
            int projectedEvents,
            int duplicateDeliveries,
            List<MissingEventView> missingEvents,
            String status,
            String snapshotAt,
            int graceSeconds
    ) {
    }

    public record MissingEventView(
            String eventId,
            int units,
            String acceptedAt,
            long ageSeconds,
            String outboxState,
            boolean overdue
    ) {
    }

    public record ReplayResult(String status, String eventId, String message) {
    }
}
