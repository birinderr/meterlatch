package com.meterlatch.integration;

import java.util.UUID;

/** A developer's backend, limited to one project. The project comes from the key, never from the request. */
public record IntegrationPrincipal(
        UUID keyId,
        UUID projectId,
        boolean canAdmit,
        boolean canRead,
        boolean projectActive
) {
}
