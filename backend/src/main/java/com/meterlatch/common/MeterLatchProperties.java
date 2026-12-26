package com.meterlatch.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "meterlatch")
public record MeterLatchProperties(
        String feature,
        int minUnits,
        int maxUnits,
        int minIdempotencyKeyLength,
        int maxIdempotencyKeyLength,
        LocalSeed localSeed,
        Outbox outbox
) {
    public record LocalSeed(
            boolean enabled,
            String tenantName,
            String apiKey,
            int monthlyLimit,
            int rateLimit,
            int rateWindowSeconds
    ) {
    }

    public record Outbox(String topic) {
    }
}
