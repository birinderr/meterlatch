package com.meterlatch.outbox;

import java.util.UUID;

public record ClaimedOutboxRecord(
        UUID id,
        UUID eventId,
        UUID tenantId,
        String topic,
        String partitionKey,
        String payload,
        int attempts,
        UUID leaseToken
) {
}
