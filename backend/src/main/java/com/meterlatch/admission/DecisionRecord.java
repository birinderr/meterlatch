package com.meterlatch.admission;

import java.time.Instant;
import java.util.UUID;

public record DecisionRecord(
        UUID id,
        UUID tenantId,
        String idempotencyKey,
        String requestFingerprint,
        String feature,
        int units,
        Instant periodStart,
        Instant periodEnd,
        String status,
        Integer httpStatus,
        String responseBody,
        UUID eventId
) {
    public boolean committed() {
        return "ACCEPTED".equals(status) || "QUOTA_EXCEEDED".equals(status);
    }
}
