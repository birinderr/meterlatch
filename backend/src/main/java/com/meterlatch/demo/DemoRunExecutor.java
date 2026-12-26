package com.meterlatch.demo;

import com.meterlatch.admission.AdmissionResult;
import com.meterlatch.admission.AdmissionService;
import com.meterlatch.admission.AdmitRequest;
import com.meterlatch.admission.AdmitResponse;
import com.meterlatch.admission.auth.TenantPrincipal;
import com.meterlatch.common.ApiError;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.MeterLatchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/** Sends scenario requests through the real admission service and records what actually happened. */
@Component
@DemoEnabled
public class DemoRunExecutor {

    private static final Logger log = LoggerFactory.getLogger(DemoRunExecutor.class);
    private static final int KEY_PREVIEW_LENGTH = 8;

    private final MeterLatchProperties meterLatchProperties;
    private final DemoProperties properties;
    private final AdmissionService admissionService;
    private final ExecutorService burstExecutor;

    public DemoRunExecutor(
            MeterLatchProperties meterLatchProperties,
            DemoProperties properties,
            AdmissionService admissionService,
            ExecutorService demoBurstExecutor
    ) {
        this.meterLatchProperties = meterLatchProperties;
        this.properties = properties;
        this.admissionService = admissionService;
        this.burstExecutor = demoBurstExecutor;
    }

    public List<Observation> execute(TenantPrincipal tenant, DemoScenario scenario, int requests, int units) {
        return switch (scenario) {
            case NORMAL -> sequential(tenant, distinct(requests, units));
            case QUOTA, RATE_LIMIT -> concurrent(tenant, distinct(requests, units));
            case IDEMPOTENCY -> sequential(tenant, repeatedKey(units));
            case DELAYED -> sequential(tenant, List.of(new Attempt(
                    1, "Delayed event", newKey(), units, Duration.ofSeconds(properties.deferSeconds())
            )));
        };
    }

    private static List<Attempt> distinct(int requests, int units) {
        return IntStream.rangeClosed(1, requests)
                .mapToObj(sequence -> new Attempt(sequence, "New key", newKey(), units, Duration.ZERO))
                .toList();
    }

    private static List<Attempt> repeatedKey(int units) {
        String key = newKey();
        return List.of(
                new Attempt(1, "First request", key, units, Duration.ZERO),
                new Attempt(2, "Same key, same body", key, units, Duration.ZERO),
                new Attempt(3, "Same key, changed units", key, units + 1, Duration.ZERO)
        );
    }

    private List<Observation> sequential(TenantPrincipal tenant, List<Attempt> attempts) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(properties.runTimeoutSeconds());
        List<Observation> observations = new ArrayList<>();
        for (Attempt attempt : attempts) {
            if (System.nanoTime() >= deadline) {
                break;
            }
            observations.add(send(tenant, attempt));
        }
        return List.copyOf(observations);
    }

    private List<Observation> concurrent(TenantPrincipal tenant, List<Attempt> attempts) {
        List<Callable<Observation>> tasks = attempts.stream()
                .<Callable<Observation>>map(attempt -> () -> send(tenant, attempt))
                .toList();
        try {
            List<Future<Observation>> futures =
                    burstExecutor.invokeAll(tasks, properties.runTimeoutSeconds(), TimeUnit.SECONDS);
            return IntStream.range(0, attempts.size())
                    .mapToObj(index -> collect(attempts.get(index), futures.get(index)))
                    .toList();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.DEPENDENCY_UNAVAILABLE,
                    "The demo run was interrupted"
            );
        }
    }

    private static Observation collect(Attempt attempt, Future<Observation> future) {
        try {
            return future.get();
        } catch (CancellationException | ExecutionException ex) {
            log.warn("Demo request has no known result sequence={}", attempt.sequence(), ex);
            return attempt.observed(null, "UNKNOWN_RESULT", null, false, null, null);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return attempt.observed(null, "UNKNOWN_RESULT", null, false, null, null);
        }
    }

    private Observation send(TenantPrincipal tenant, Attempt attempt) {
        long startedAt = System.nanoTime();
        try {
            AdmissionResult result = admissionService.admit(
                    tenant,
                    attempt.key(),
                    new AdmitRequest(meterLatchProperties.feature(), attempt.units()),
                    UUID.randomUUID().toString(),
                    attempt.publishDelay()
            );
            String eventId = result.body() instanceof AdmitResponse accepted ? accepted.eventId() : null;
            String code = result.body() instanceof ApiError error ? error.code() : "ACCEPTED";
            return attempt.observed(
                    result.status().value(),
                    code,
                    eventId,
                    result.replayed(),
                    result.retryAfterSeconds(),
                    elapsedMillis(startedAt)
            );
        } catch (ApiException ex) {
            return attempt.observed(
                    ex.status().value(), ex.code(), null, false, ex.retryAfterSeconds(), elapsedMillis(startedAt)
            );
        } catch (RuntimeException ex) {
            log.error("Demo request failed tenantId={}", tenant.tenantId(), ex);
            return attempt.observed(
                    HttpStatus.SERVICE_UNAVAILABLE.value(),
                    ErrorCodes.DEPENDENCY_UNAVAILABLE,
                    null,
                    false,
                    null,
                    elapsedMillis(startedAt)
            );
        }
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private static Long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    private record Attempt(int sequence, String label, String key, int units, Duration publishDelay) {

        Observation observed(
                Integer httpStatus,
                String code,
                String eventId,
                boolean replayed,
                Integer retryAfterSeconds,
                Long durationMs
        ) {
            return new Observation(
                    sequence,
                    label,
                    key.substring(0, KEY_PREVIEW_LENGTH),
                    units,
                    httpStatus,
                    code,
                    eventId,
                    replayed,
                    retryAfterSeconds,
                    durationMs
            );
        }
    }

    /** {@code httpStatus} and {@code durationMs} are null when the run timed out before a result. */
    public record Observation(
            int sequence,
            String label,
            String keyPreview,
            int units,
            Integer httpStatus,
            String code,
            String eventId,
            boolean replayed,
            Integer retryAfterSeconds,
            Long durationMs
    ) {
    }
}
