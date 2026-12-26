package com.meterlatch.metering;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;

class ConsumerFailureIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

    @Autowired
    private JdbcClient jdbcClient;

    @MockitoBean
    private MeteringCommitGuard commitGuard;

    private AdmitHttpClient admitClient;

    @BeforeEach
    void setUp() {
        admitClient = new AdmitHttpClient(objectMapper, port);
    }

    @Test
    void failedConsumerTransactionLeavesNoPartialProjectionAndRedeliverySucceedsOnce() {
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.getAndIncrement() == 0) {
                throw new IllegalStateException("injected metering failure");
            }
            return null;
        }).when(commitGuard).afterLedgerInserted();

        AdmissionFixture.SeededTenant tenant = fixture.createTenant("ConsumerFail", "key-" + UUID.randomUUID(), 100);
        assertThat(admitClient.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1).status()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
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
            assertThat(ledger).isEqualTo(1);
            assertThat(projected).isEqualTo(1);
        });
        assertThat(calls.get()).isGreaterThanOrEqualTo(2);
    }
}
