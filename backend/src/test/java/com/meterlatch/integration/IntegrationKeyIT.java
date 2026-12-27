package com.meterlatch.integration;

import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.DeveloperApp;
import com.meterlatch.support.MutableClock;
import com.meterlatch.support.Operator;
import com.meterlatch.support.Operator.ProjectKey;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;

import static com.meterlatch.support.Operator.assignment;
import static org.assertj.core.api.Assertions.assertThat;

@Import(IntegrationKeyIT.ClockOverride.class)
class IntegrationKeyIT extends PostgresIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    private static final String BOTH = "\"ADMIT\",\"READ\"";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcClient jdbc;

    private Operator owner;
    private String project;

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
        owner = Operator.register(mapper, port);
        project = owner.createProject();
        owner.createMeter(project, "api_calls");
        String free = owner.publishedVersion(project, "free", "api_calls", 5);
        String customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(free, "CURRENT")));
    }

    @Test
    void theKeyIsShownOnceAndOnlyItsHashIsStored() {
        ProjectKey key = owner.createKey(project, BOTH);

        String list = owner.get(project + "/keys").body();

        assertThat(key.secret()).startsWith("mlk_").hasSizeGreaterThan(40);
        assertThat(list).contains(key.secret().substring(0, 10)).doesNotContain(key.secret());
        String stored = jdbc.sql("SELECT string_agg(k::text, ' ') FROM control.integration_keys k")
                .query(String.class).single();
        String audit = jdbc.sql("SELECT string_agg(a::text, ' ') FROM control.audit_log a")
                .query(String.class).single();
        assertThat(stored + audit).doesNotContain(key.secret());
        app(key).ok(app(key).admit("customer-1", "api_calls", 1));
    }

    @Test
    void aRevokedKeyStopsAtOnceAndOthersKeepWorking() {
        ProjectKey old = owner.createKey(project, BOTH);
        ProjectKey replacement = owner.createKey(project, BOTH);

        JsonNode revoked = owner.ok(owner.post(old.path() + "/revoke", ""));

        assertThat(revoked.get("status").asString()).isEqualTo("REVOKED");
        app(old).refused(app(old).admit("customer-1", "api_calls", 1), 401, "INVALID_CREDENTIAL");
        app(replacement).ok(app(replacement).admit("customer-1", "api_calls", 1));
        owner.ok(owner.post(old.path() + "/revoke", ""));
    }

    @Test
    void aKeyStopsWhenItExpires() {
        JsonNode created = owner.ok(owner.post(
                project + "/keys", "{\"label\":\"Trial\",\"scopes\":[\"READ\"],\"expiresInDays\":1}"));
        DeveloperApp app = new DeveloperApp(mapper, port, created.get("secret").asString());

        clock.setInstant(NOW.plus(Duration.ofDays(1)).minusSeconds(1));
        app.ok(app.allowance("customer-1", "api_calls"));

        clock.setInstant(NOW.plus(Duration.ofDays(1)));
        app.refused(app.allowance("customer-1", "api_calls"), 401, "INVALID_CREDENTIAL");
    }

    @Test
    void eachScopeOpensOnlyItsOwnEndpoint() {
        DeveloperApp admitOnly = app(owner.createKey(project, "\"ADMIT\""));
        DeveloperApp readOnly = app(owner.createKey(project, "\"READ\""));

        admitOnly.ok(admitOnly.admit("customer-1", "api_calls", 1));
        admitOnly.refused(admitOnly.allowance("customer-1", "api_calls"), 403, "INSUFFICIENT_SCOPE");
        readOnly.ok(readOnly.allowance("customer-1", "api_calls"));
        readOnly.refused(readOnly.admit("customer-1", "api_calls", 1), 403, "INSUFFICIENT_SCOPE");
    }

    @Test
    void keysAndSessionsAreNotInterchangeable() {
        ProjectKey key = owner.createKey(project, BOTH);
        DeveloperApp withSession = new DeveloperApp(mapper, port, owner.token());
        DeveloperApp withNothing = new DeveloperApp(mapper, port, null);
        ApiHttpClient http = new ApiHttpClient(mapper, port);

        withSession.refused(withSession.admit("customer-1", "api_calls", 1), 401, "INVALID_CREDENTIAL");
        withNothing.refused(withNothing.admit("customer-1", "api_calls", 1), 401, "INVALID_CREDENTIAL");
        assertThat(http.get(key.secret(), project + "/keys").status()).isEqualTo(401);
        assertThat(http.get(key.secret(), "/api/v2/auth/me").status()).isEqualTo(401);
        assertThat(http.get(key.secret(), "/api/v1/usage/summary").status()).isEqualTo(401);
    }

    @Test
    void anotherPersonCannotSeeCreateOrRevokeKeys() {
        ProjectKey key = owner.createKey(project, BOTH);
        Operator stranger = Operator.register(mapper, port);

        stranger.refused(stranger.get(project + "/keys"), 404, "NOT_FOUND");
        stranger.refused(stranger.post(project + "/keys", "{\"label\":\"x\",\"scopes\":[\"READ\"]}"), 404, "NOT_FOUND");
        stranger.refused(stranger.post(key.path() + "/revoke", ""), 404, "NOT_FOUND");
        app(key).ok(app(key).allowance("customer-1", "api_calls"));
    }

    @Test
    void theNumberOfActiveKeysIsLimitedAndRevokingFreesASlot() {
        ProjectKey first = owner.createKey(project, BOTH);
        for (int i = 1; i < 10; i++) {
            owner.createKey(project, BOTH);
        }
        String another = "{\"label\":\"x\",\"scopes\":[\"READ\"]}";

        owner.refused(owner.post(project + "/keys", another), 409, "LIMIT_REACHED");
        owner.ok(owner.post(first.path() + "/revoke", ""));
        owner.ok(owner.post(project + "/keys", another));
    }

    @Test
    void aKeyNeedsANameAndAtLeastOneKnownScope() {
        owner.refused(owner.post(project + "/keys", "{\"label\":\" \",\"scopes\":[\"READ\"]}"), 400, "INVALID_REQUEST");
        owner.refused(owner.post(project + "/keys", "{\"label\":\"x\",\"scopes\":[]}"), 400, "INVALID_REQUEST");
        owner.refused(owner.post(project + "/keys", "{\"label\":\"x\",\"scopes\":[\"ADMIN\"]}"), 400, "INVALID_REQUEST");
    }

    private DeveloperApp app(ProjectKey key) {
        return new DeveloperApp(mapper, port, key.secret());
    }

    @TestConfiguration
    static class ClockOverride {
        @Bean
        @Primary
        MutableClock clock() {
            return new MutableClock(NOW);
        }
    }
}
