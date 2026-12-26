package com.meterlatch.admission;

import java.time.Instant;

public record QuotaBucket(
        int usedUnits,
        int quotaLimit,
        Instant periodEnd
) {
}
