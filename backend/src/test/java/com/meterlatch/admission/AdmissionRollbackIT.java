package com.meterlatch.admission;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;

class AdmissionRollbackIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

    @MockitoBean
    private AdmissionCommitGuard commitGuard;

    private AdmitHttpClient client;

    @BeforeEach
    void setUp() {
        client = new AdmitHttpClient(objectMapper, port);
    }

    @Test
    void failureBeforeCommitLeavesNoPartialQuotaDecisionOrOutbox() {
        doThrow(new IllegalStateException("injected failure")).when(commitGuard).afterQuotaReserved();
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("Rollback", "key-" + UUID.randomUUID(), 10);

        AdmitHttpClient.HttpResult response = client.admit(
                tenant.apiKey(),
                UUID.randomUUID().toString(),
                "api_calls",
                1
        );

        assertThat(response.status()).isEqualTo(503);
        assertThat(objectMapper.readTree(response.body()).get("code").asText()).isEqualTo("DEPENDENCY_UNAVAILABLE");
        assertThat(fixture.counts(tenant.tenantId())).isEqualTo(new AdmissionFixture.Counts(0, 0, 0, 0, 0));
    }
}
