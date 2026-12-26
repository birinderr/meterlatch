package com.meterlatch.ratelimit;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RedisUnavailableIT extends PostgresIntegrationTest {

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
        unpauseSharedRedis();
    }

    @AfterEach
    void restoreRedis() {
        unpauseSharedRedis();
    }

    @Test
    void redisOutageFailsClosedForNewRequestsButAllowsCommittedReplay() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("RedisDown", "key-" + UUID.randomUUID(), 50);
        String committedKey = UUID.randomUUID().toString();
        AdmitHttpClient.HttpResult accepted = client.admit(tenant.apiKey(), committedKey, "api_calls", 1);
        assertThat(accepted.status()).isEqualTo(200);

        pauseSharedRedis();

        AdmitHttpClient.HttpResult unavailable = client.admit(
                tenant.apiKey(),
                UUID.randomUUID().toString(),
                "api_calls",
                1
        );
        AdmitHttpClient.HttpResult replay = client.admit(tenant.apiKey(), committedKey, "api_calls", 1);

        assertThat(unavailable.status()).isEqualTo(503);
        assertThat(objectMapper.readTree(unavailable.body()).get("code").asText()).isEqualTo("DEPENDENCY_UNAVAILABLE");
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.replayedHeader()).isEqualTo("true");
        assertThat(fixture.counts(tenant.tenantId()).usedUnits()).isEqualTo(1);
        assertThat(fixture.counts(tenant.tenantId()).accepted()).isEqualTo(1);
    }

    private static void pauseSharedRedis() {
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
    }

    private static void unpauseSharedRedis() {
        Boolean paused = REDIS.getDockerClient()
                .inspectContainerCmd(REDIS.getContainerId())
                .exec()
                .getState()
                .getPaused();
        if (Boolean.TRUE.equals(paused)) {
            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
    }
}
