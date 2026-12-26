package com.meterlatch.admission;

public record AdmitResponse(
        String decision,
        String eventId,
        String feature,
        int units,
        int quotaLimit,
        int usedUnits,
        int remainingUnits,
        String periodStart,
        String periodEnd
) {
}
