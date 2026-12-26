package com.meterlatch.demo;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "meterlatch.demo")
public record DemoProperties(
        boolean enabled,
        int sessionTtlMinutes,
        int maxActiveSessions,
        int maxSessionsPerHour,
        int maxRunsPerSession,
        int maxRunsPerDay,
        int maxConcurrentRuns,
        int burstThreads,
        int runTimeoutSeconds,
        int runLeaseSeconds,
        int deferSeconds,
        int cleanupGraceMinutes,
        int cleanupBatchSize
) {
}
