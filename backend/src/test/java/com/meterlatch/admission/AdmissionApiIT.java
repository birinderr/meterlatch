package com.meterlatch.admission;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AdmissionApiIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

    private AdmitHttpClient client;

    @BeforeEach
    void setUp() {
        client = new AdmitHttpClient(objectMapper, port);
    }

    @Test
    void acceptsUsageAndReplaysTheOriginalReceipt() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("Acme", "key-" + UUID.randomUUID(), 100);
        String idempotencyKey = UUID.randomUUID().toString();

        AdmitHttpClient.HttpResult first = client.admit(tenant.apiKey(), idempotencyKey, "api_calls", 1);
        AdmitHttpClient.HttpResult replay = client.admit(tenant.apiKey(), idempotencyKey, "api_calls", 1);

        AdmitResponse firstBody = first.as(objectMapper, AdmitResponse.class);
        AdmitResponse replayBody = replay.as(objectMapper, AdmitResponse.class);
        assertThat(first.status()).isEqualTo(200);
        assertThat(firstBody.decision()).isEqualTo("ACCEPTED");
        assertThat(firstBody.usedUnits()).isEqualTo(1);
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.replayedHeader()).isEqualTo("true");
        assertThat(replayBody).isEqualTo(firstBody);
        assertThat(fixture.counts(tenant.tenantId())).isEqualTo(new AdmissionFixture.Counts(1, 1, 0, 1, 0));
    }

    @Test
    void rejectsChangedPayloadForTheSameIdempotencyKey() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("Beta", "key-" + UUID.randomUUID(), 100);
        String idempotencyKey = UUID.randomUUID().toString();

        assertThat(client.admit(tenant.apiKey(), idempotencyKey, "api_calls", 1).status()).isEqualTo(200);
        AdmitHttpClient.HttpResult conflict = client.admit(tenant.apiKey(), idempotencyKey, "api_calls", 2);

        assertThat(conflict.status()).isEqualTo(409);
        assertThat(objectMapper.readTree(conflict.body()).get("code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(fixture.counts(tenant.tenantId()).usedUnits()).isEqualTo(1);
    }

    @Test
    void rejectsMissingCredentialsAndInvalidUnits() {
        AdmitHttpClient.HttpResult unauthorized = client.admit(null, UUID.randomUUID().toString(), "api_calls", 1);
        assertThat(unauthorized.status()).isEqualTo(401);

        AdmissionFixture.SeededTenant tenant = fixture.createTenant("Gamma", "key-" + UUID.randomUUID(), 100);
        AdmitHttpClient.HttpResult invalid = client.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 0);
        assertThat(invalid.status()).isEqualTo(400);
        JsonNode error = objectMapper.readTree(invalid.body());
        assertThat(error.get("code").asText()).isEqualTo("INVALID_REQUEST");
    }

    @Test
    void isolatesTenantsThatReuseTheSameIdempotencyKey() {
        String sharedKey = UUID.randomUUID().toString();
        AdmissionFixture.SeededTenant tenantA = fixture.createTenant("TenantA", "key-a-" + UUID.randomUUID(), 10);
        AdmissionFixture.SeededTenant tenantB = fixture.createTenant("TenantB", "key-b-" + UUID.randomUUID(), 10);

        AdmitResponse a = client.admit(tenantA.apiKey(), sharedKey, "api_calls", 1).as(objectMapper, AdmitResponse.class);
        AdmitResponse b = client.admit(tenantB.apiKey(), sharedKey, "api_calls", 1).as(objectMapper, AdmitResponse.class);

        assertThat(a.eventId()).isNotEqualTo(b.eventId());
        assertThat(fixture.counts(tenantA.tenantId()).usedUnits()).isEqualTo(1);
        assertThat(fixture.counts(tenantB.tenantId()).usedUnits()).isEqualTo(1);
    }
}
