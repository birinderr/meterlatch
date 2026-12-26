package com.meterlatch.admission;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrentQuotaIT extends PostgresIntegrationTest {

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
    void concurrentDistinctKeysNeverOvershootQuota() throws Exception {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("Burst", "key-" + UUID.randomUUID(), 30);
        int attempts = 100;
        ExecutorService pool = Executors.newFixedThreadPool(20);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                futures.add(pool.submit(() -> client.admit(
                        tenant.apiKey(),
                        UUID.randomUUID().toString(),
                        "api_calls",
                        1
                ).status()));
            }
            int accepted = 0;
            int rejected = 0;
            for (Future<Integer> future : futures) {
                int status = future.get();
                if (status == 200) {
                    accepted++;
                } else if (status == 429) {
                    rejected++;
                } else {
                    throw new AssertionError("Unexpected status " + status);
                }
            }
            AdmissionFixture.Counts counts = fixture.counts(tenant.tenantId());
            assertThat(accepted).isEqualTo(30);
            assertThat(rejected).isEqualTo(70);
            assertThat(counts.usedUnits()).isEqualTo(30);
            assertThat(counts.accepted()).isEqualTo(30);
            assertThat(counts.rejected()).isEqualTo(70);
            assertThat(counts.outbox()).isEqualTo(30);
            assertThat(counts.inProgress()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentDuplicateKeysConsumeQuotaOnce() throws Exception {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("Dupes", "key-" + UUID.randomUUID(), 30);
        String sharedKey = UUID.randomUUID().toString();
        int attempts = 20;
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<AdmitHttpClient.HttpResult>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                futures.add(pool.submit(() -> client.admit(tenant.apiKey(), sharedKey, "api_calls", 1)));
            }
            String eventId = null;
            for (Future<AdmitHttpClient.HttpResult> future : futures) {
                AdmitHttpClient.HttpResult result = future.get();
                assertThat(result.status()).isEqualTo(200);
                AdmitResponse body = result.as(objectMapper, AdmitResponse.class);
                if (eventId == null) {
                    eventId = body.eventId();
                } else {
                    assertThat(body.eventId()).isEqualTo(eventId);
                }
            }
            assertThat(fixture.counts(tenant.tenantId())).isEqualTo(new AdmissionFixture.Counts(1, 1, 0, 1, 0));
        } finally {
            pool.shutdownNow();
        }
    }
}
