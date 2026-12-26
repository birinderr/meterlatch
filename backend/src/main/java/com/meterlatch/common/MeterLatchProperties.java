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
        Outbox outbox,
        Kafka kafka,
        Relay relay,
        Reconciliation reconciliation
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

    public record Kafka(String dltTopic, String consumerGroup) {
    }

    public record Relay(
            boolean enabled,
            int batchSize,
            long pollMs,
            int leaseSeconds,
            int publishTimeoutMs,
            int maxBackoffSeconds
    ) {
    }

    public record Reconciliation(int graceSeconds, int maxPageSize) {
    }
}
