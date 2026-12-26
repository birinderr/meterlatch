package com.meterlatch.reconciliation;

import com.meterlatch.admission.AdmitResponse;
import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class LostEventRepairIT extends PostgresIntegrationTest {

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
    void publishedButLostEventIsRebuiltFromItsReceipt() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("LostEvent", "key-" + UUID.randomUUID(), 100);
        String eventId = admitAndAwaitSync(tenant, 3);
        update("DELETE FROM metering.usage_ledger WHERE tenant_id = :tenantId", tenant);
        update("DELETE FROM metering.usage_projection WHERE tenant_id = :tenantId", tenant);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            ReconciliationService.ReconciliationSnapshot lost = snapshot(tenant);
            assertThat(lost.status()).isEqualTo("PENDING");
            assertThat(lost.missingEvents()).singleElement().satisfies(missing -> {
                assertThat(missing.eventId()).isEqualTo(eventId);
                assertThat(missing.outboxState()).isEqualTo("PUBLISHED");
                assertThat(missing.overdue()).isTrue();
            });
        });

        AdmitHttpClient.HttpResult replay = replay(tenant, eventId);
        assertThat(replay.status()).isEqualTo(202);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            ReconciliationService.ReconciliationSnapshot repaired = snapshot(tenant);
            assertThat(repaired.status()).isEqualTo("IN_SYNC");
            assertThat(repaired.ledgerUnits()).isEqualTo(3);
            assertThat(repaired.projectedUnits()).isEqualTo(3);
            assertThat(repaired.quotaUsedUnits()).isEqualTo(3);
        });
        List<String> payloads = jdbcClient.sql("SELECT payload::text FROM admission.outbox WHERE tenant_id = :tenantId")
                .param("tenantId", tenant.tenantId())
                .query(String.class)
                .list();
        assertThat(payloads).hasSize(2);
        assertThat(payloads.get(0)).isEqualTo(payloads.get(1));
        Integer audits = jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM admission.reconciliation_actions
                        WHERE tenant_id = :tenantId AND event_id = :eventId AND action = 'REPLAY'
                        """)
                .param("tenantId", tenant.tenantId())
                .param("eventId", UUID.fromString(eventId))
                .query(Integer.class)
                .single();
        assertThat(audits).isEqualTo(1);
    }

    @Test
    void projectionThatDisagreesWithLedgerIsMismatch() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("BadProjection", "key-" + UUID.randomUUID(), 100);
        admitAndAwaitSync(tenant, 1);

        update("UPDATE metering.usage_projection SET total_units = total_units + 5 WHERE tenant_id = :tenantId", tenant);

        assertThat(snapshot(tenant).status()).isEqualTo("MISMATCH");
    }

    @Test
    void quotaThatDisagreesWithAcceptedDecisionsIsMismatch() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("BadQuota", "key-" + UUID.randomUUID(), 100);
        admitAndAwaitSync(tenant, 1);

        update("UPDATE admission.quota_buckets SET used_units = used_units + 1 WHERE tenant_id = :tenantId", tenant);

        assertThat(snapshot(tenant).status()).isEqualTo("MISMATCH");
    }

    @Test
    void rejectsUnknownAndMalformedEventIds() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("BadReplay", "key-" + UUID.randomUUID(), 100);

        assertThat(replay(tenant, UUID.randomUUID().toString()).status()).isEqualTo(404);
        AdmitHttpClient.HttpResult malformed = replay(tenant, "not-a-uuid");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(objectMapper.readTree(malformed.body()).get("code").asText()).isEqualTo("INVALID_REQUEST");
    }

    private String admitAndAwaitSync(AdmissionFixture.SeededTenant tenant, int units) {
        AdmitHttpClient.HttpResult admitted =
                admitClient.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", units);
        assertThat(admitted.status()).isEqualTo(200);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(snapshot(tenant).status()).isEqualTo("IN_SYNC");
            assertThat(snapshot(tenant).ledgerUnits()).isEqualTo(units);
            Integer published = jdbcClient.sql("""
                            SELECT COUNT(*)
                            FROM admission.outbox
                            WHERE tenant_id = :tenantId AND state = 'PUBLISHED'
                            """)
                    .param("tenantId", tenant.tenantId())
                    .query(Integer.class)
                    .single();
            assertThat(published).isEqualTo(1);
        });
        return admitted.as(objectMapper, AdmitResponse.class).eventId();
    }

    private ReconciliationService.ReconciliationSnapshot snapshot(AdmissionFixture.SeededTenant tenant) {
        return apiClient.read(
                apiClient.get(tenant.apiKey(), "/api/v1/reconciliation"),
                ReconciliationService.ReconciliationSnapshot.class
        );
    }

    private AdmitHttpClient.HttpResult replay(AdmissionFixture.SeededTenant tenant, String eventId) {
        return apiClient.post(tenant.apiKey(), "/api/v1/reconciliation/" + eventId + "/replay");
    }

    private void update(String sql, AdmissionFixture.SeededTenant tenant) {
        assertThat(jdbcClient.sql(sql).param("tenantId", tenant.tenantId()).update()).isEqualTo(1);
    }
}
