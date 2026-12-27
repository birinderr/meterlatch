package com.meterlatch.guest;

import com.meterlatch.admission.AdmissionResult;
import com.meterlatch.common.ApiError;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.enforcement.ProjectAdmissionService;
import com.meterlatch.enforcement.ProjectAdmitRequest;
import com.meterlatch.enforcement.ProjectAdmitResponse;
import com.meterlatch.guest.GuestRepository.AttemptRow;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.integration.IntegrationPrincipal;
import com.meterlatch.workspace.WorkspaceAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Sends real admission requests for the signed-in person, using a project key that never leaves
 * the server. The same quota, rate limit and retry rules apply as for a customer's own app.
 */
@Service
@GuestEnabled
public class PlaygroundService {

    private static final Logger log = LoggerFactory.getLogger(PlaygroundService.class);

    private final GuestProperties properties;
    private final GuestRepository guests;
    private final WorkspaceAccess access;
    private final ProjectAdmissionService admission;
    private final ExecutorService burst;
    private final Clock clock;
    private final Semaphore slots;
    private final TransactionTemplate transaction;

    public PlaygroundService(
            GuestProperties properties,
            GuestRepository guests,
            WorkspaceAccess access,
            ProjectAdmissionService admission,
            ExecutorService guestBurstExecutor,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.properties = properties;
        this.guests = guests;
        this.access = access;
        this.admission = admission;
        this.burst = guestBurstExecutor;
        this.clock = clock;
        this.slots = new Semaphore(properties.maxConcurrentRuns());
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public RunResult run(OperatorPrincipal operator, UUID workspaceId, UUID projectId, RunRequest request) {
        requireOwner(operator, workspaceId, projectId);
        boolean guest = guests.isGuest(workspaceId);
        if (!guest && "DELAY".equals(request.kind())) {
            throw ApiException.invalid("Holding a record back is only for a guest visit");
        }
        int operations = request.operations() == null ? 1 : request.operations();
        if (operations < 1 || operations > properties.maxOperationsPerRun()) {
            throw ApiException.invalid("operations must be between 1 and " + properties.maxOperationsPerRun());
        }
        int units = request.units() == null ? 1 : request.units();
        if (units < 1 || units > ProjectAdmitRequest.MAX_UNITS) {
            throw ApiException.invalid("units must be between 1 and " + ProjectAdmitRequest.MAX_UNITS);
        }
        String customer = blankTo(request.customerId(), guest ? "sample-customer" : "");
        String meter = blankTo(request.meterKey(), guest ? "document_analyses" : "");
        if (customer.isEmpty() || meter.isEmpty()) {
            throw ApiException.invalid("Choose a customer and a meter");
        }
        if (!slots.tryAcquire()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.DEMO_LIMIT_REACHED,
                    "Other playground runs are in progress; try again in a few seconds"
            );
        }
        try {
            return runClaimed(workspaceId, projectId, guest, request, operations, units, customer, meter);
        } finally {
            slots.release();
        }
    }

    public List<AttemptView> recent(OperatorPrincipal operator, UUID workspaceId, UUID projectId) {
        access.forReading(operator, workspaceId, projectId);
        return guests.recent(workspaceId, projectId, 30).stream().map(PlaygroundService::view).toList();
    }

    public ReleaseResult release(OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID eventId) {
        requireOwner(operator, workspaceId, projectId);
        if (!guests.isGuest(workspaceId)) {
            throw ApiException.notFound("Event was not found");
        }
        boolean released = guests.release(workspaceId, eventId, clock.instant());
        if (!released && !guests.held(workspaceId, eventId, clock.instant())) {
            // Already on its way, or never held. Either way the visitor can keep watching.
            return new ReleaseResult(eventId, "ALREADY_RELEASED");
        }
        return new ReleaseResult(eventId, released ? "RELEASED" : "ALREADY_RELEASED");
    }

    /** Ownership is checked in a short transaction. Admission must not hold the project lock. */
    private void requireOwner(OperatorPrincipal operator, UUID workspaceId, UUID projectId) {
        transaction.executeWithoutResult(status -> access.forChange(operator, workspaceId, projectId));
    }

    private RunResult runClaimed(
            UUID workspaceId,
            UUID projectId,
            boolean guest,
            RunRequest request,
            int operations,
            int units,
            String customer,
            String meter
    ) {
        int attempts = "RETRY".equals(request.kind()) ? 2 : operations;
        if (guest && !guests.claim(workspaceId, 1, attempts, properties.maxRuns(), properties.maxAttempts())) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ErrorCodes.DEMO_LIMIT_REACHED,
                    "This visit has used its playground allowance"
            );
        }
        UUID keyId = guest
                ? guests.playgroundKey(workspaceId).orElseThrow(() -> ApiException.notFound("Playground key was not found"))
                : guests.admitKey(projectId, clock.instant()).orElseThrow(() -> ApiException.invalid(
                        "Create a key that can admit requests before using the playground"));
        IntegrationPrincipal caller = new IntegrationPrincipal(keyId, projectId, true, true, true);
        UUID runId = UUID.randomUUID();
        Instant started = clock.instant();
        List<AttemptView> results = "BURST".equals(request.kind())
                ? burst(caller, workspaceId, projectId, runId, operations, units, customer, meter)
                : sequential(caller, workspaceId, projectId, runId, request, operations, units, customer, meter);
        GuestRepository.GuestRow usage = guest ? guests.usageByWorkspace(workspaceId) : null;
        return new RunResult(
                runId,
                request.kind() == null ? "ONE" : request.kind(),
                results,
                usage == null ? -1 : properties.maxRuns() - usage.runsUsed(),
                usage == null ? -1 : properties.maxAttempts() - usage.attemptsUsed(),
                clock.instant().toEpochMilli() - started.toEpochMilli()
        );
    }

    private List<AttemptView> sequential(
            IntegrationPrincipal caller,
            UUID workspaceId,
            UUID projectId,
            UUID runId,
            RunRequest request,
            int operations,
            int units,
            String customer,
            String meter
    ) {
        List<AttemptView> results = new ArrayList<>();
        if ("RETRY".equals(request.kind())) {
            String operationId = operationId(request.operationId());
            results.add(send(caller, workspaceId, projectId, runId, 1, operationId, customer, meter, units, false));
            results.add(send(caller, workspaceId, projectId, runId, 2, operationId, customer, meter, units, false));
            return List.copyOf(results);
        }
        boolean hold = "DELAY".equals(request.kind());
        for (int sequence = 1; sequence <= operations; sequence++) {
            results.add(send(
                    caller, workspaceId, projectId, runId, sequence, operationId(null), customer, meter, units, hold));
        }
        return List.copyOf(results);
    }

    private List<AttemptView> burst(
            IntegrationPrincipal caller,
            UUID workspaceId,
            UUID projectId,
            UUID runId,
            int operations,
            int units,
            String customer,
            String meter
    ) {
        List<Callable<AttemptView>> tasks = new ArrayList<>();
        for (int sequence = 1; sequence <= operations; sequence++) {
            int current = sequence;
            tasks.add(() -> send(
                    caller, workspaceId, projectId, runId, current, operationId(null), customer, meter, units, false));
        }
        try {
            List<Future<AttemptView>> futures = burst.invokeAll(tasks, properties.runTimeoutSeconds(), TimeUnit.SECONDS);
            List<AttemptView> results = new ArrayList<>();
            for (int index = 0; index < futures.size(); index++) {
                results.add(futures.get(index).isCancelled()
                        ? unknown(workspaceId, projectId, runId, index + 1, customer, meter, units)
                        : futures.get(index).get());
            }
            return List.copyOf(results);
        } catch (Exception ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE, ErrorCodes.DEPENDENCY_UNAVAILABLE, "The playground run stopped");
        }
    }

    private AttemptView send(
            IntegrationPrincipal caller,
            UUID workspaceId,
            UUID projectId,
            UUID runId,
            int sequence,
            String operationId,
            String customer,
            String meter,
            int units,
            boolean hold
    ) {
        long started = System.nanoTime();
        Integer status = null;
        String code = null;
        UUID decisionId = null;
        UUID eventId = null;
        boolean replayed = false;
        Integer retryAfter = null;
        try {
            AdmissionResult result = admission.admit(
                    caller, operationId, new ProjectAdmitRequest(customer, meter, units), runId.toString());
            status = result.status().value();
            replayed = result.replayed();
            retryAfter = result.retryAfterSeconds();
            if (result.body() instanceof ProjectAdmitResponse receipt) {
                code = "ACCEPTED";
                decisionId = UUID.fromString(receipt.decisionId());
                eventId = UUID.fromString(receipt.eventId());
                if (hold) {
                    guests.hold(workspaceId, eventId, clock.instant().plusSeconds(properties.deferSeconds()));
                }
            } else if (result.body() instanceof ApiError error) {
                code = error.code();
            }
        } catch (ApiException ex) {
            status = ex.status().value();
            code = ex.code();
            retryAfter = ex.retryAfterSeconds();
        } catch (RuntimeException ex) {
            log.error("Playground request failed workspaceId={}", workspaceId, ex);
            status = 503;
            code = ErrorCodes.DEPENDENCY_UNAVAILABLE;
        }
        int duration = (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        AttemptRow row = new AttemptRow(
                UUID.randomUUID(), workspaceId, runId, sequence, operationId, customer, meter, units,
                status, code, decisionId, eventId, replayed, duration, retryAfter, clock.instant());
        guests.insertAttempt(row, projectId);
        return view(row);
    }

    private AttemptView unknown(
            UUID workspaceId, UUID projectId, UUID runId, int sequence, String customer, String meter, int units
    ) {
        AttemptRow row = new AttemptRow(
                UUID.randomUUID(), workspaceId, runId, sequence, "timed-out", customer, meter, units,
                null, "UNKNOWN_RESULT", null, null, false, null, null, clock.instant());
        guests.insertAttempt(row, projectId);
        return view(row);
    }

    private static String operationId(String given) {
        if (given != null && !given.isBlank()) {
            return given.trim();
        }
        return "play-" + UUID.randomUUID();
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static AttemptView view(AttemptRow row) {
        return new AttemptView(
                row.id(), row.sequence(), row.operationId(), row.customerId(), row.meterKey(), row.units(),
                row.httpStatus(), row.code(), row.eventId(), row.replayed(), row.durationMs(), row.retryAfter());
    }

    public record RunRequest(
            String kind, Integer operations, Integer units, String customerId, String meterKey, String operationId
    ) {
    }

    public record AttemptView(
            UUID id, int sequence, String operationId, String customerId, String meterKey, int units,
            Integer httpStatus, String code, UUID eventId, boolean replayed, Integer durationMs, Integer retryAfter
    ) {
    }

    public record RunResult(
            UUID runId, String kind, List<AttemptView> attempts, int runsLeft, int attemptsLeft, long durationMs
    ) {
    }

    public record ReleaseResult(UUID eventId, String status) {
    }
}
