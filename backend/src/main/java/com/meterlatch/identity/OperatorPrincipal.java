package com.meterlatch.identity;

import java.util.UUID;

/** A signed-in person. Never used for server-to-server metering. */
public record OperatorPrincipal(UUID userId, String email, UUID sessionId) {
}
