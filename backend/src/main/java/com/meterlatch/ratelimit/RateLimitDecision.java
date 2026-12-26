package com.meterlatch.ratelimit;

public record RateLimitDecision(
        boolean allowed,
        int remaining,
        long resetAtEpochSeconds
) {
}
