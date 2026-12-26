package com.meterlatch.admission;

public record PlanSnapshot(
        int monthlyLimit,
        int rateLimit,
        int rateWindowSeconds
) {
}
