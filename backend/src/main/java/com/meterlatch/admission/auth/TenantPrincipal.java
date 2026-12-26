package com.meterlatch.admission.auth;

import java.time.Instant;
import java.util.UUID;

public record TenantPrincipal(
        UUID tenantId,
        String name,
        boolean active,
        Instant demoExpiresAt
) {
    public boolean demo() {
        return demoExpiresAt != null;
    }

    public boolean expired(Instant now) {
        return demoExpiresAt != null && !now.isBefore(demoExpiresAt);
    }
}
