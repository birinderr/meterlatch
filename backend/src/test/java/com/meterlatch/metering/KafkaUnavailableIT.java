package com.meterlatch.metering;

import com.meterlatch.admission.UsageQueryService;
import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class KafkaUnavailableIT extends PostgresIntegrationTest {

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
        unpauseKafka();
    }

    @AfterEach
    void restoreKafka() {
        unpauseKafka();
    }

    @Test
    void admissionsStayDurableWhileKafkaIsDownAndProjectionCatchesUpAfterRecovery() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("KafkaDown", "key-" + UUID.randomUUID(), 100);
        pauseKafka();

        AdmitHttpClient.HttpResult admitted = admitClient.admit(
                tenant.apiKey(),
                UUID.randomUUID().toString(),
                "api_calls",
                1
        );
        assertThat(admitted.status()).isEqualTo(200);
        assertThat(fixture.counts(tenant.tenantId()).usedUnits()).isEqualTo(1);

        // Recovery only means something once a publish has really failed and been rescheduled.
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            Integer rescheduled = jdbcClient.sql("""
                            SELECT COUNT(*)
                            FROM admission.outbox
                            WHERE tenant_id = :tenantId
                              AND state = 'PENDING'
                              AND attempts >= 1
                              AND error_summary IS NOT NULL
                              AND lease_token IS NULL
                            """)
                    .param("tenantId", tenant.tenantId())
                    .query(Integer.class)
                    .single();
            assertThat(rescheduled).isEqualTo(1);
        });
        Integer ledger = jdbcClient.sql("SELECT COUNT(*) FROM metering.usage_ledger WHERE tenant_id = :tenantId")
                .param("tenantId", tenant.tenantId())
                .query(Integer.class)
                .single();
        assertThat(ledger).isZero();

        unpauseKafka();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            UsageQueryService.UsageSummary summary = apiClient.read(
                    apiClient.get(tenant.apiKey(), "/api/v1/usage/summary"),
                    UsageQueryService.UsageSummary.class
            );
            assertThat(summary.projectedUnits()).isEqualTo(1);
            assertThat(summary.reconciliationStatus()).isEqualTo("IN_SYNC");
        });
    }

    private static void pauseKafka() {
        KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
    }

    private static void unpauseKafka() {
        Boolean paused = KAFKA.getDockerClient()
                .inspectContainerCmd(KAFKA.getContainerId())
                .exec()
                .getState()
                .getPaused();
        if (Boolean.TRUE.equals(paused)) {
            KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
    }
}
