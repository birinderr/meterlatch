package com.meterlatch.reconciliation;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.admission.PeriodParser;
import com.meterlatch.audit.AuditLog;
import com.meterlatch.catalog.MeterRepository;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.MeterLatchProperties;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.outbox.OutboxRelayRepository;
import com.meterlatch.outbox.OutboxRepository;
import com.meterlatch.outbox.ProjectUsageEvent;
import com.meterlatch.reconciliation.ProjectReconciliationRepository.Comparison;
import com.meterlatch.reconciliation.ProjectReconciliationRepository.MissingRow;
import com.meterlatch.workspace.ProjectScope;
import com.meterlatch.workspace.WorkspaceAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Compares what was allowed with what was recorded, and sends a lost event again. */
@Service
public class ProjectReconciliationService {

    private static final int MAX_MISSING_SHOWN = 50;

    private final MeterLatchProperties properties;
    private final ProjectReconciliationRepository repository;
    private final MeterRepository meterRepository;
    private final OutboxRepository outboxRepository;
    private final OutboxRelayRepository relayRepository;
    private final WorkspaceAccess access;
    private final AuditLog auditLog;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ProjectReconciliationService(
            MeterLatchProperties properties,
            ProjectReconciliationRepository repository,
            MeterRepository meterRepository,
            OutboxRepository outboxRepository,
            OutboxRelayRepository relayRepository,
            WorkspaceAccess access,
            AuditLog auditLog,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.properties = properties;
        this.repository = repository;
        this.meterRepository = meterRepository;
        this.outboxRepository = outboxRepository;
        this.relayRepository = relayRepository;
        this.access = access;
        this.auditLog = auditLog;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report check(OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID meterId, String month) {
        access.forReading(operator, workspaceId, projectId);
        meterRepository.find(projectId, meterId).orElseThrow(() -> ApiException.notFound("Meter was not found"));
        BillingPeriod period = PeriodParser.resolve(month, clock);
        Comparison comparison = repository.compare(projectId, meterId, period);
        List<MissingRow> rows = repository.missing(projectId, meterId, period.start(), MAX_MISSING_SHOWN);
        Instant now = clock.instant();
        Instant overdueBefore = now.minusSeconds(properties.reconciliation().graceSeconds());
        List<MissingEvent> missing = rows.stream()
                .map(row -> new MissingEvent(
                        row.eventId(), row.customerId(), row.units(), row.acceptedAt(), row.outboxState(),
                        row.acceptedAt().isBefore(overdueBefore)))
                .toList();
        return new Report(
                period.yearMonth(),
                status(comparison, missing),
                comparison,
                rows.isEmpty() ? 0 : rows.getFirst().total(),
                missing,
                properties.reconciliation().graceSeconds(),
                now
        );
    }

    /** Never touches the quota. The consumer still counts the event once if the first copy also arrives. */
    @Transactional
    public Replay replay(OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID eventId) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        ProjectUsageEvent event = repository.originalEvent(projectId, eventId)
                .orElseThrow(() -> ApiException.notFound("Event was not found"));
        if (repository.ledgerContains(projectId, eventId)) {
            return new Replay(eventId, ReplayStatus.ALREADY_COUNTED);
        }
        if (relayRepository.hasActivePublication(eventId)) {
            return new Replay(eventId, ReplayStatus.ALREADY_QUEUED);
        }
        outboxRepository.insertPendingForProject(
                UUID.randomUUID(),
                eventId,
                projectId,
                properties.outbox().topic(),
                projectId + ":" + event.customerId(),
                objectMapper.writeValueAsString(event),
                clock.instant()
        );
        auditLog.record(workspaceId, projectId, scope.actorId(), "EVENT_REPLAYED", eventId, event.units() + " units");
        return new Replay(eventId, ReplayStatus.QUEUED);
    }

    /** The oldest missing event comes first, so it alone decides whether anything is overdue. */
    private static Status status(Comparison comparison, List<MissingEvent> missing) {
        if (comparison.mismatchedCustomers() > 0) {
            return Status.MISMATCH;
        }
        if (missing.isEmpty()) {
            return Status.IN_SYNC;
        }
        return missing.getFirst().overdue() ? Status.OVERDUE : Status.PENDING;
    }

    /** MISMATCH needs a person: records that change together disagree, and sending events again cannot fix that. */
    public enum Status { IN_SYNC, PENDING, OVERDUE, MISMATCH }

    public enum ReplayStatus { QUEUED, ALREADY_QUEUED, ALREADY_COUNTED }

    public record Report(
            String period, Status status, Comparison totals, long missingEvents,
            List<MissingEvent> oldestMissing, int graceSeconds, Instant checkedAt
    ) {
    }

    public record MissingEvent(
            UUID eventId, String customerId, int units, Instant acceptedAt, String outboxState, boolean overdue
    ) {
    }

    public record Replay(UUID eventId, ReplayStatus status) {
    }
}
