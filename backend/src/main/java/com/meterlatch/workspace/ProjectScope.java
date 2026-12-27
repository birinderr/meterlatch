package com.meterlatch.workspace;

import java.util.UUID;

/** Proof that a user may use a project. Services take this instead of raw IDs from the URL. */
public record ProjectScope(UUID workspaceId, UUID projectId, UUID actorId) {
}
