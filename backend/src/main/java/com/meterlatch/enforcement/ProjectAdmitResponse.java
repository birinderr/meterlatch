package com.meterlatch.enforcement;

/** Stored with the decision and returned unchanged on every replay. */
public record ProjectAdmitResponse(
        String decision,
        String decisionId,
        String eventId,
        String customerId,
        String meterKey,
        int units,
        long quotaLimit,
        long usedUnits,
        long remainingUnits,
        String periodStart,
        String periodEnd
) {
}
