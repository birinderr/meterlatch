package com.meterlatch.client;

import java.time.Duration;
import java.time.Instant;

/** The server's answer. Do the work only for {@link Accepted}. */
public sealed interface AdmitResult {

    /**
     * The units are counted.
     *
     * @param replayed true when this operation had already been accepted, so nothing more was counted
     */
    record Accepted(
            String decisionId,
            long quotaLimit,
            long usedUnits,
            long remainingUnits,
            Instant periodEnd,
            boolean replayed
    ) implements AdmitResult {
    }

    /** The customer has used this month's allowance. The answer for this operation will not change. */
    record QuotaExceeded(Instant resetsAt) implements AdmitResult {
    }

    /** Too many calls in a short time. Nothing was counted; the same operation may be sent again later. */
    record RateLimited(Duration retryAfter) implements AdmitResult {
    }
}
