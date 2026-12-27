package com.meterlatch.guest;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Caps for a visitor's workspace. They are small so a public try-out cannot use up the free services. */
@ConfigurationProperties(prefix = "meterlatch.guest")
public record GuestProperties(
        boolean enabled,
        int ttlMinutes,
        int maxActiveGuests,
        int maxGuestsPerHour,
        int maxGuestsPerDay,
        int maxProjects,
        int maxMeters,
        int maxPlans,
        int maxVersions,
        int maxCustomers,
        int maxActiveKeys,
        int maxRuns,
        int maxOperationsPerRun,
        int maxAttempts,
        int maxConcurrentRuns,
        int burstThreads,
        int runTimeoutSeconds,
        int deferSeconds,
        int cleanupGraceMinutes,
        int cleanupBatchSize
) {
}
