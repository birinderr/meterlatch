package com.meterlatch.integration;

import com.meterlatch.admission.auth.ApiKeyHasher;
import com.meterlatch.audit.AuditLog;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.AccountProperties;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.integration.IntegrationKeyRepository.KeyScope;
import com.meterlatch.integration.IntegrationKeyRepository.KeyStatus;
import com.meterlatch.integration.IntegrationKeyRepository.KeyView;
import com.meterlatch.integration.IntegrationKeyRepository.NewKey;
import com.meterlatch.workspace.ProjectScope;
import com.meterlatch.workspace.WorkspaceAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class IntegrationKeyService {

    private static final String KEY_PREFIX = "mlk_";
    private static final int KEY_BYTES = 32;
    /** Enough to recognise a key in a list, far too little to guess the rest. */
    private static final int SHOWN_LENGTH = KEY_PREFIX.length() + 6;

    private final com.meterlatch.guest.WorkspaceLimits limits;
    private final IntegrationKeyRepository keyRepository;
    private final ApiKeyHasher hasher;
    private final WorkspaceAccess access;
    private final AuditLog auditLog;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public IntegrationKeyService(
            com.meterlatch.guest.WorkspaceLimits limits,
            IntegrationKeyRepository keyRepository,
            ApiKeyHasher hasher,
            WorkspaceAccess access,
            AuditLog auditLog,
            Clock clock
    ) {
        this.limits = limits;
        this.keyRepository = keyRepository;
        this.hasher = hasher;
        this.access = access;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    public Optional<IntegrationPrincipal> authenticate(String rawKey) {
        if (!rawKey.startsWith(KEY_PREFIX)) {
            return Optional.empty();
        }
        return keyRepository.findUsable(hasher.hash(rawKey), clock.instant());
    }

    public PageResponse<KeyView> list(OperatorPrincipal operator, UUID workspaceId, UUID projectId, Paging paging) {
        access.forReading(operator, workspaceId, projectId);
        return new PageResponse<>(
                keyRepository.list(projectId, clock.instant(), paging),
                paging.page(),
                paging.size(),
                keyRepository.count(projectId)
        );
    }

    @Transactional
    public CreatedKey create(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            String label,
            Set<KeyScope> scopes,
            Integer expiresInDays
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        Instant now = clock.instant();
        if (keyRepository.countUsable(projectId, now) >= limits.maxKeys(workspaceId)) {
            throw ApiException.conflict(
                    ErrorCodes.LIMIT_REACHED,
                    "A project can have at most " + limits.maxKeys(workspaceId) + " active keys; revoke one first"
            );
        }
        String rawKey = newKey();
        String shown = rawKey.substring(0, SHOWN_LENGTH);
        UUID id = UUID.randomUUID();
        keyRepository.insert(id, projectId, new NewKey(
                label.trim(),
                shown,
                hasher.hash(rawKey),
                scopes.contains(KeyScope.ADMIT),
                scopes.contains(KeyScope.READ),
                expiresInDays == null ? null : now.plus(Duration.ofDays(expiresInDays))
        ), now);
        auditLog.record(workspaceId, projectId, scope.actorId(), "KEY_CREATED", id, shown);
        return new CreatedKey(rawKey, require(projectId, id));
    }

    /** Takes effect for the next request. Repeating it changes nothing. */
    @Transactional
    public KeyView revoke(OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID keyId) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        KeyView key = require(projectId, keyId);
        if (key.status() == KeyStatus.REVOKED) {
            return key;
        }
        keyRepository.revoke(projectId, keyId, clock.instant());
        auditLog.record(workspaceId, projectId, scope.actorId(), "KEY_REVOKED", keyId, key.prefix());
        return require(projectId, keyId);
    }

    private KeyView require(UUID projectId, UUID keyId) {
        return keyRepository.find(projectId, keyId, clock.instant())
                .orElseThrow(() -> ApiException.notFound("Key was not found"));
    }

    private String newKey() {
        byte[] bytes = new byte[KEY_BYTES];
        random.nextBytes(bytes);
        return KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** The only time the key is ever returned. */
    public record CreatedKey(String secret, KeyView key) {

        /** Keeps the key out of logs. */
        @Override
        public String toString() {
            return "CreatedKey[" + key.prefix() + "]";
        }
    }
}
