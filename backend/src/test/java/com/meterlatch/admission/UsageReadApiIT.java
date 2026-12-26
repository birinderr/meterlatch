package com.meterlatch.admission;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class UsageReadApiIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

    @Autowired
    private JdbcClient jdbcClient;

    private AdmitHttpClient admitClient;
    private ApiHttpClient apiClient;

    @BeforeEach
    void setUp() {
        admitClient = new AdmitHttpClient(objectMapper, port);
        apiClient = new ApiHttpClient(objectMapper, port);
    }

    @Test
    void summaryBeforeAnyUsageShowsPlanLimitsAndZeroCounts() {
        AdmissionFixture.SeededTenant tenant = createTenant("EmptySummary", 100);

        JsonNode summary = get(tenant, "/api/v1/usage/summary");

        assertThat(summary.get("quotaLimit").asInt()).isEqualTo(100);
        assertThat(summary.get("acceptedUnits").asInt()).isZero();
        assertThat(summary.get("remainingUnits").asInt()).isEqualTo(100);
        assertThat(summary.get("projectedUnits").asInt()).isZero();
        assertThat(summary.get("reconciliationStatus").asText()).isEqualTo("IN_SYNC");
    }

    @Test
    void decisionsArePagedNewestFirstAndTenantScoped() {
        AdmissionFixture.SeededTenant tenant = createTenant("Decisions", 2);
        AdmissionFixture.SeededTenant other = createTenant("DecisionsOther", 2);
        admit(tenant, 200);
        admit(tenant, 200);
        admit(tenant, 429);

        JsonNode first = get(tenant, "/api/v1/usage/decisions?page=0&size=2");
        JsonNode second = get(tenant, "/api/v1/usage/decisions?page=1&size=2");

        assertThat(first.get("total").asInt()).isEqualTo(3);
        assertThat(first.get("items").size()).isEqualTo(2);
        assertThat(first.get("items").get(0).get("status").asText()).isEqualTo("QUOTA_EXCEEDED");
        assertThat(first.get("items").get(0).path("eventId").isTextual()).isFalse();
        assertThat(first.get("items").get(1).get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(second.get("items").size()).isEqualTo(1);
        assertThat(second.get("items").get(0).get("decisionId").asText())
                .isNotEqualTo(first.get("items").get(1).get("decisionId").asText());
        assertThat(get(other, "/api/v1/usage/decisions").get("total").asInt()).isZero();
        assertThat(get(other, "/api/v1/usage/events").get("total").asInt()).isZero();
    }

    @Test
    void eventStatusFollowsOutboxAndLedgerState() {
        AdmissionFixture.SeededTenant tenant = createTenant("Events", 100);
        admit(tenant, 200);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(eventStatus(tenant)).isEqualTo("PROCESSED");
            assertThat(outboxState(tenant)).isEqualTo("PUBLISHED");
        });

        // Timestamps are set explicitly so each status is deterministic rather than a race with the relay.
        update("DELETE FROM metering.usage_ledger WHERE tenant_id = :tenantId", tenant);
        update("UPDATE admission.outbox SET created_at = now() + interval '1 hour' WHERE tenant_id = :tenantId", tenant);
        assertThat(eventStatus(tenant)).isEqualTo("PUBLISHED");

        update("UPDATE admission.outbox SET state = 'PENDING', next_attempt_at = now() + interval '1 hour' "
                + "WHERE tenant_id = :tenantId", tenant);
        assertThat(eventStatus(tenant)).isEqualTo("PENDING");

        update("UPDATE admission.outbox SET created_at = now() - interval '1 hour' WHERE tenant_id = :tenantId", tenant);
        assertThat(eventStatus(tenant)).isEqualTo("OVERDUE");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/usage/decisions?page=-1",
            "/api/v1/usage/decisions?size=0",
            "/api/v1/usage/events?size=101",
            "/api/v1/usage/events?page=abc",
            "/api/v1/usage/summary?period=2026-13",
            "/api/v1/reconciliation?period=december"
    })
    void rejectsInvalidQueryParameters(String path) {
        AdmissionFixture.SeededTenant tenant = createTenant("BadQuery", 10);

        AdmitHttpClient.HttpResult result = apiClient.get(tenant.apiKey(), path);

        assertThat(result.status()).isEqualTo(400);
        assertThat(objectMapper.readTree(result.body()).get("code").asText()).isEqualTo("INVALID_REQUEST");
    }

    @Test
    void pageBeyondTheEndIsEmptyEvenForTheLargestPageNumber() {
        AdmissionFixture.SeededTenant tenant = createTenant("HugePage", 10);

        assertThat(get(tenant, "/api/v1/usage/decisions?size=100&page=" + Integer.MAX_VALUE).get("items").size()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/usage/summary",
            "/api/v1/usage/decisions",
            "/api/v1/usage/events",
            "/api/v1/reconciliation"
    })
    void requiresCredentials(String path) {
        assertThat(apiClient.get(null, path).status()).isEqualTo(401);
        assertThat(apiClient.get("unknown-key", path).status()).isEqualTo(401);
    }

    private AdmissionFixture.SeededTenant createTenant(String name, int monthlyLimit) {
        return fixture.createTenant(name, "key-" + UUID.randomUUID(), monthlyLimit);
    }

    private void admit(AdmissionFixture.SeededTenant tenant, int expectedStatus) {
        assertThat(admitClient.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1).status())
                .isEqualTo(expectedStatus);
    }

    private JsonNode get(AdmissionFixture.SeededTenant tenant, String path) {
        AdmitHttpClient.HttpResult result = apiClient.get(tenant.apiKey(), path);
        assertThat(result.status()).as(result.body()).isEqualTo(200);
        return objectMapper.readTree(result.body());
    }

    private String eventStatus(AdmissionFixture.SeededTenant tenant) {
        return get(tenant, "/api/v1/usage/events").get("items").get(0).get("status").asText();
    }

    private String outboxState(AdmissionFixture.SeededTenant tenant) {
        return jdbcClient.sql("SELECT state FROM admission.outbox WHERE tenant_id = :tenantId")
                .param("tenantId", tenant.tenantId())
                .query(String.class)
                .single();
    }

    private void update(String sql, AdmissionFixture.SeededTenant tenant) {
        assertThat(jdbcClient.sql(sql).param("tenantId", tenant.tenantId()).update()).isEqualTo(1);
    }
}
