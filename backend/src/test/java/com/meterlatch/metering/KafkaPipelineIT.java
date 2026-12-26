package com.meterlatch.metering;

import com.meterlatch.admission.AdmitResponse;
import com.meterlatch.admission.UsageQueryService;
import com.meterlatch.reconciliation.ReconciliationService;
import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class KafkaPipelineIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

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
    void acceptedUsageProjectsAndSummaryConverges() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("KafkaOk", "key-" + UUID.randomUUID(), 100);
        AdmitHttpClient.HttpResult admitted = admitClient.admit(
                tenant.apiKey(),
                UUID.randomUUID().toString(),
                "api_calls",
                1
        );
        assertThat(admitted.status()).isEqualTo(200);
        AdmitResponse receipt = admitted.as(objectMapper, AdmitResponse.class);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            UsageQueryService.UsageSummary summary = apiClient.read(
                    apiClient.get(tenant.apiKey(), "/api/v1/usage/summary"),
                    UsageQueryService.UsageSummary.class
            );
            assertThat(summary.acceptedUnits()).isEqualTo(1);
            assertThat(summary.projectedUnits()).isEqualTo(1);
            assertThat(summary.pendingUnits()).isZero();
            assertThat(summary.reconciliationStatus()).isEqualTo("IN_SYNC");
        });

        ReconciliationService.ReconciliationSnapshot snapshot = apiClient.read(
                apiClient.get(tenant.apiKey(), "/api/v1/reconciliation"),
                ReconciliationService.ReconciliationSnapshot.class
        );
        assertThat(snapshot.status()).isEqualTo("IN_SYNC");
        assertThat(snapshot.ledgerUnits()).isEqualTo(1);
        assertThat(receipt.eventId()).isNotBlank();
    }

    @Test
    void duplicateDeliveryDoesNotDoubleCount() throws Exception {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("KafkaDup", "key-" + UUID.randomUUID(), 100);
        AdmitHttpClient.HttpResult admitted = admitClient.admit(
                tenant.apiKey(),
                UUID.randomUUID().toString(),
                "api_calls",
                1
        );
        AdmitResponse receipt = admitted.as(objectMapper, AdmitResponse.class);
        awaitProjected(tenant.apiKey(), 1);

        String payload = jdbcClient.sql("SELECT payload::text FROM admission.outbox WHERE event_id = :eventId")
                .param("eventId", UUID.fromString(receipt.eventId()))
                .query(String.class)
                .single();
        kafkaTemplate.send("usage.accepted.v1", tenant.tenantId().toString(), payload).get(10, TimeUnit.SECONDS);
        kafkaTemplate.send("usage.accepted.v1", tenant.tenantId().toString(), payload).get(10, TimeUnit.SECONDS);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            Integer ledger = jdbcClient.sql("SELECT COUNT(*) FROM metering.usage_ledger WHERE tenant_id = :tenantId")
                    .param("tenantId", tenant.tenantId())
                    .query(Integer.class)
                    .single();
            Integer projected = jdbcClient.sql("""
                            SELECT COALESCE(SUM(total_units), 0)
                            FROM metering.usage_projection
                            WHERE tenant_id = :tenantId
                            """)
                    .param("tenantId", tenant.tenantId())
                    .query(Integer.class)
                    .single();
            Integer duplicates = jdbcClient.sql("""
                            SELECT COALESCE(SUM(duplicate_deliveries), 0)
                            FROM metering.usage_projection
                            WHERE tenant_id = :tenantId
                            """)
                    .param("tenantId", tenant.tenantId())
                    .query(Integer.class)
                    .single();
            assertThat(ledger).isEqualTo(1);
            assertThat(projected).isEqualTo(1);
            assertThat(duplicates).isGreaterThanOrEqualTo(1);
        });
    }

    private void awaitProjected(String apiKey, int units) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            UsageQueryService.UsageSummary summary = apiClient.read(
                    apiClient.get(apiKey, "/api/v1/usage/summary"),
                    UsageQueryService.UsageSummary.class
            );
            assertThat(summary.projectedUnits()).isEqualTo(units);
        });
    }
}
