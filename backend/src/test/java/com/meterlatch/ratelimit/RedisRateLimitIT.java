package com.meterlatch.ratelimit;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class RedisRateLimitIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private AdmitHttpClient client;

    @BeforeEach
    void setUp() {
        client = new AdmitHttpClient(objectMapper, port);
    }

    @Test
    void combinedClientsCannotExceedSharedFixedWindow() throws Exception {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant(
                "RateBurst",
                "key-" + UUID.randomUUID(),
                1_000,
                5,
                30
        );
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<AdmitHttpClient.HttpResult>> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                futures.add(pool.submit(() -> client.admit(
                        tenant.apiKey(),
                        UUID.randomUUID().toString(),
                        "api_calls",
                        1
                )));
            }
            int accepted = 0;
            int rateLimited = 0;
            for (Future<AdmitHttpClient.HttpResult> future : futures) {
                AdmitHttpClient.HttpResult result = future.get();
                if (result.status() == 200) {
                    accepted++;
                } else if (result.status() == 429) {
                    JsonNode body = objectMapper.readTree(result.body());
                    assertThat(body.get("code").asText()).isEqualTo("RATE_LIMITED");
                    assertThat(result.retryAfterHeader()).isNotBlank();
                    rateLimited++;
                } else {
                    throw new AssertionError("Unexpected status " + result.status() + " body=" + result.body());
                }
            }
            assertThat(accepted).isEqualTo(5);
            assertThat(rateLimited).isEqualTo(15);
            assertThat(fixture.counts(tenant.tenantId()).usedUnits()).isEqualTo(5);
            assertThat(fixture.counts(tenant.tenantId()).accepted()).isEqualTo(5);
            assertThat(fixture.counts(tenant.tenantId()).rejected()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void limitedKeyReceivesTtl() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant(
                "RateTtl",
                "key-" + UUID.randomUUID(),
                1_000,
                2,
                30
        );
        assertThat(client.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1).status()).isEqualTo(200);
        assertThat(client.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1).status()).isEqualTo(200);
        AdmitHttpClient.HttpResult limited = client.admit(
                tenant.apiKey(),
                UUID.randomUUID().toString(),
                "api_calls",
                1
        );
        assertThat(limited.status()).isEqualTo(429);
        assertThat(objectMapper.readTree(limited.body()).get("code").asText()).isEqualTo("RATE_LIMITED");

        String redisKey = "ml:rl:" + tenant.tenantId() + ":api_calls";
        Long ttl = redisTemplate.getExpire(redisKey, TimeUnit.SECONDS);
        assertThat(ttl).isNotNull().isPositive().isLessThanOrEqualTo(60);
    }

    @Test
    void windowResetAllowsTrafficAgain() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant(
                "RateReset",
                "key-" + UUID.randomUUID(),
                1_000,
                1,
                4
        );
        assertThat(client.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1).status()).isEqualTo(200);
        assertThat(client.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1).status()).isEqualTo(429);
        await().atMost(8, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(client.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1).status())
                        .isEqualTo(200)
        );
        assertThat(fixture.counts(tenant.tenantId()).usedUnits()).isEqualTo(2);
    }
}
