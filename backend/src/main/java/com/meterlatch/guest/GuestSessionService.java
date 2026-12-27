package com.meterlatch.guest;

import com.meterlatch.admission.auth.ApiKeyHasher;
import com.meterlatch.catalog.MeterService;
import com.meterlatch.catalog.PlanCatalogController.LimitRequest;
import com.meterlatch.catalog.PlanCatalogService;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.customers.CustomerService;
import com.meterlatch.customers.CustomerService.EffectiveFrom;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.integration.IntegrationKeyRepository.KeyScope;
import com.meterlatch.integration.IntegrationKeyService;
import com.meterlatch.workspace.ProjectRepository.ProjectView;
import com.meterlatch.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A visit with no account: a real workspace, filled with starter data, that expires. */
@Service
@GuestEnabled
public class GuestSessionService {

    private static final Logger log = LoggerFactory.getLogger(GuestSessionService.class);
    private static final String TOKEN_PREFIX = "mls_";
    private static final int TOKEN_BYTES = 32;
    private static final String METER = "document_analyses";
    private static final String CUSTOMER = "sample-customer";

    private final GuestProperties properties;
    private final GuestBudget budget;
    private final GuestRepository guests;
    private final WorkspaceService workspaces;
    private final MeterService meters;
    private final PlanCatalogService plans;
    private final CustomerService customers;
    private final IntegrationKeyService keys;
    private final ApiKeyHasher hasher;
    private final PasswordEncoder passwords;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public GuestSessionService(
            GuestProperties properties,
            GuestBudget budget,
            GuestRepository guests,
            WorkspaceService workspaces,
            MeterService meters,
            PlanCatalogService plans,
            CustomerService customers,
            IntegrationKeyService keys,
            ApiKeyHasher hasher,
            PasswordEncoder passwords,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.properties = properties;
        this.budget = budget;
        this.guests = guests;
        this.workspaces = workspaces;
        this.meters = meters;
        this.plans = plans;
        this.customers = customers;
        this.keys = keys;
        this.hasher = hasher;
        this.passwords = passwords;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public GuestSession create() {
        budget.takeSession();
        String token = newToken();
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant expiresAt = now.plus(Duration.ofMinutes(properties.ttlMinutes()));
        String email = "guest-" + userId + "@guest.invalid";
        UUID projectId = transaction.execute(status -> {
            guests.lockCreation();
            if (guests.countActive(now) >= properties.maxActiveGuests()) {
                throw new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        ErrorCodes.DEMO_LIMIT_REACHED,
                        "Too many guest visits are open; try again in a few minutes"
                );
            }
            guests.insertGuest(
                    userId, workspaceId, email, passwords.encode(newToken()), hasher.hash(token),
                    sessionId, now, expiresAt);
            return startProduct(new OperatorPrincipal(userId, email, sessionId), workspaceId);
        });
        log.info("Created guest workspace workspaceId={} expiresAt={}", workspaceId, expiresAt);
        return new GuestSession(
                token,
                email,
                workspaceId,
                projectId,
                expiresAt.toString(),
                properties.maxRuns(),
                properties.maxAttempts(),
                METER,
                CUSTOMER,
                3
        );
    }

    private UUID startProduct(OperatorPrincipal guest, UUID workspaceId) {
        ProjectView project = workspaces.createProject(guest, workspaceId, "docs-api", "Docs API");
        meters.create(guest, workspaceId, project.id(), METER, "Document analyses", "analyses");
        UUID planId = plans.create(guest, workspaceId, project.id(), "free", "Free").plan().id();
        plans.replaceLimits(guest, workspaceId, project.id(), planId, 1, List.of(
                new LimitRequest(METER, 3L, 30, 60)));
        UUID versionId = plans.publish(guest, workspaceId, project.id(), planId, 1).versions().getFirst().id();
        UUID customerId = customers.create(guest, workspaceId, project.id(), CUSTOMER, "Sample customer").id();
        customers.assign(guest, workspaceId, project.id(), customerId, versionId, EffectiveFrom.CURRENT);
        UUID keyId = keys.create(
                guest, workspaceId, project.id(), "Playground", Set.of(KeyScope.ADMIT, KeyScope.READ), null)
                .key().id();
        guests.startUsage(workspaceId, keyId);
        return project.id();
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** The token is the same kind a signed-in person uses, and it ends when the visit ends. */
    public record GuestSession(
            String token,
            String email,
            UUID workspaceId,
            UUID projectId,
            String expiresAt,
            int runsAllowed,
            int attemptsAllowed,
            String meterKey,
            String customerId,
            int monthlyQuota
    ) {
    }
}
