package com.meterlatch.outbox;

public record UsageAcceptedEvent(
        int schemaVersion,
        String eventId,
        String type,
        String tenantId,
        String feature,
        int units,
        String periodStart,
        String acceptedAt
) {
    public static final int SCHEMA_VERSION = 1;
    public static final String TYPE = "USAGE_ACCEPTED";
}
