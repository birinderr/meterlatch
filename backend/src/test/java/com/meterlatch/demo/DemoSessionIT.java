package com.meterlatch.demo;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.metering.InvalidUsageEventException;
import com.meterlatch.metering.MeteringService;
import com.meterlatch.outbox.UsageAcceptedEvent;
import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.AdmitHttpClient.HttpResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DemoSessionIT extends DemoTestSupport {

    @Autowired
    private AdmissionFixture fixture;

    @Autowired
    private DemoSessionService sessionService;

    @Autowired
    private MeteringService meteringService;

    @Test
    void sessionsCannotSeeEachOther() {
        String first = newSession("NORMAL");
        String second = newSession("NORMAL");
        String eventId = run(first, "{\"requests\":2,\"units\":1}")
                .get("observations").get(0).get("eventId").asString();

        assertThat(get(first, "/api/v1/usage/decisions").get("total").asInt()).isEqualTo(2);
        assertThat(get(second, "/api/v1/usage/decisions").get("total").asInt()).isZero();
        assertThat(get(second, "/api/v1/usage/events").get("total").asInt()).isZero();
        assertThat(get(second, "/api/v1/usage/summary").get("acceptedUnits").asInt()).isZero();
        assertThat(api.post(second, "/api/v1/reconciliation/" + eventId + "/replay").status()).isEqualTo(404);
    }

    @Test
    void demoAndTenantCredentialsHaveSeparatePermissions() {
        String token = newSession("NORMAL");
        String apiKey = "ml_test_" + UUID.randomUUID();
        fixture.createTenant("Real tenant", apiKey, 100);

        HttpResult directAdmit = new AdmitHttpClient(objectMapper, port())
                .admit(token, UUID.randomUUID().toString(), "api_calls", 1);
        assertThat(directAdmit.status()).isEqualTo(403);
        assertThat(json(directAdmit).get("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(requestRun(apiKey, "{}").status()).isEqualTo(403);
        assertThat(requestRun(null, "{}").status()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"scenario\":\"UNLIMITED\"}", "{\"scenario\":\"NORMAL\",\"monthlyLimit\":999}"})
    void rejectsUnknownScenariosAndVisitorSuppliedLimits(String body) {
        assertThat(api.postJson(null, "/api/v1/demo/sessions", body).status()).isEqualTo(400);
    }

    @ParameterizedTest
    @CsvSource({"QUOTA,101,1", "QUOTA,0,1", "NORMAL,21,1", "NORMAL,1,11", "NORMAL,1,0", "NORMAL,-1,1"})
    void rejectsRunsOutsideTheScenarioBounds(String scenario, int requests, int units) {
        String token = newSession(scenario);

        HttpResult result = requestRun(token, "{\"requests\":" + requests + ",\"units\":" + units + "}");

        assertThat(result.status()).isEqualTo(400);
        assertThat(get(token, "/api/v1/usage/decisions").get("total").asInt()).isZero();
    }

    @Test
    void sessionStopsAfterItsLastRun() {
        String token = newSession("IDEMPOTENCY");
        for (int remaining = 4; remaining >= 0; remaining--) {
            assertThat(run(token, "{}").get("runsRemaining").asInt()).isEqualTo(remaining);
        }

        HttpResult sixth = requestRun(token, "{}");

        assertThat(sixth.status()).isEqualTo(429);
        assertThat(json(sixth).get("code").asString()).isEqualTo("DEMO_LIMIT_REACHED");
        assertThat(get(token, "/api/v1/usage/summary").get("acceptedUnits").asInt()).isEqualTo(5);
    }

    @Test
    void onlyOneRunAtATimeAndAnAbandonedRunExpires() {
        String token = newSession("NORMAL");
        UUID tenantId = tenantIdOf(token);
        setRunLease(tenantId, "now() + interval '1 minute'");

        HttpResult blocked = requestRun(token, "{}");
        assertThat(blocked.status()).isEqualTo(409);
        assertThat(json(blocked).get("code").asString()).isEqualTo("RUN_IN_PROGRESS");

        setRunLease(tenantId, "now() - interval '1 second'");
        assertThat(requestRun(token, "{}").status()).isEqualTo(200);
    }

    @Test
    void expiredSessionIsRejectedAndIgnoresLateEvents() {
        String token = newSession("DELAYED");
        UUID tenantId = tenantIdOf(token);
        String eventId = run(token, "{\"units\":4}").get("observations").get(0).get("eventId").asString();
        expireAt(tenantId, Instant.now().minusSeconds(1));

        assertThat(requestRun(token, "{}").status()).isEqualTo(401);
        assertThat(api.get(token, "/api/v1/usage/summary").status()).isEqualTo(401);

        meteringService.apply(event(tenantId, eventId, 4));
        assertThat(rows("metering.usage_ledger", tenantId)).isZero();
        assertThat(rows("metering.usage_projection", tenantId)).isZero();
    }

    @Test
    void cleanupRemovesOnlyExpiredDemoTenants() {
        String expired = newSession("DELAYED");
        String active = newSession("DELAYED");
        UUID expiredId = tenantIdOf(expired);
        UUID activeId = tenantIdOf(active);
        String eventId = run(expired, "{\"units\":4}").get("observations").get(0).get("eventId").asString();
        run(active, "{\"units\":4}");
        UUID realId = fixture.createTenant("Kept tenant", "ml_test_" + UUID.randomUUID(), 100).tenantId();

        expireAt(expiredId, Instant.now().minus(1, ChronoUnit.MINUTES));
        sessionService.deleteExpired();
        assertThat(rows("admission.decisions", expiredId)).as("inside the grace period").isEqualTo(1);

        expireAt(expiredId, Instant.now().minus(1, ChronoUnit.HOURS));
        sessionService.deleteExpired();

        for (String table : new String[]{
                "admission.decisions", "admission.outbox", "admission.quota_buckets",
                "admission.tenant_plans", "admission.demo_sessions"
        }) {
            assertThat(rows(table, expiredId)).as(table).isZero();
        }
        assertThat(tenantExists(expiredId)).isFalse();
        assertThat(tenantExists(activeId)).isTrue();
        assertThat(rows("admission.decisions", activeId)).isEqualTo(1);
        assertThat(tenantExists(realId)).isTrue();
        assertThatThrownBy(() -> meteringService.apply(event(expiredId, eventId, 4)))
                .isInstanceOf(InvalidUsageEventException.class);
        assertThat(rows("metering.usage_ledger", expiredId)).isZero();
    }

    @Test
    void storesOnlyAHashOfTheSessionToken() {
        String token = newSession("NORMAL");

        String stored = jdbcClient.sql("SELECT api_key_hash FROM admission.tenants WHERE id = :id")
                .param("id", tenantIdOf(token))
                .query(String.class)
                .single();

        assertThat(token).startsWith("mld_").hasSizeGreaterThan(40);
        assertThat(stored).hasSize(64).doesNotContain(token);
    }

    @Test
    void browserAccessIsLimitedToConfiguredOrigins() throws Exception {
        assertThat(preflight("http://localhost:4200").headers().firstValue("Access-Control-Allow-Origin"))
                .contains("http://localhost:4200");
        HttpResponse<Void> denied = preflight("https://attacker.example");
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    private HttpResponse<Void> preflight(String origin) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port() + "/api/v1/demo/runs"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type")
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.discarding());
        }
    }

    private void setRunLease(UUID tenantId, String sqlExpression) {
        jdbcClient.sql("UPDATE admission.demo_sessions SET run_token = gen_random_uuid(), run_lease_until = "
                        + sqlExpression + " WHERE tenant_id = :id")
                .param("id", tenantId)
                .update();
    }

    private boolean tenantExists(UUID tenantId) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM admission.tenants WHERE id = :id)")
                .param("id", tenantId)
                .query(Boolean.class)
                .single();
    }

    private UsageAcceptedEvent event(UUID tenantId, String eventId, int units) {
        return new UsageAcceptedEvent(
                UsageAcceptedEvent.SCHEMA_VERSION,
                eventId,
                UsageAcceptedEvent.TYPE,
                tenantId.toString(),
                "api_calls",
                units,
                BillingPeriod.containing(Instant.now()).start().toString(),
                Instant.now().toString()
        );
    }
}
