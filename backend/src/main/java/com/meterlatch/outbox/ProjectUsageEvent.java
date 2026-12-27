package com.meterlatch.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Version 2 of the usage event, for configured projects. It shares the topic with version 1.
 * It carries internal IDs only: no project key, and nothing the developer calls the customer.
 */
public record ProjectUsageEvent(
        int schemaVersion,
        UUID eventId,
        String type,
        UUID projectId,
        UUID customerId,
        UUID meterId,
        UUID planVersionId,
        Instant periodStart,
        long quotaLimit,
        int units,
        Instant acceptedAt
) {
    public static final int SCHEMA_VERSION = 2;
    public static final String TYPE = "USAGE_ACCEPTED";
}
