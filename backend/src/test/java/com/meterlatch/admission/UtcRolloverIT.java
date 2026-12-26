package com.meterlatch.admission;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.MutableClock;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Import(UtcRolloverIT.ClockOverride.class)
class UtcRolloverIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

    @Autowired
    private MutableClock clock;

    private AdmitHttpClient client;

    @BeforeEach
    void setUp() {
        client = new AdmitHttpClient(objectMapper, port);
    }

    @Test
    void newPeriodGetsFreshQuotaAndReplayKeepsOriginalPeriod() {
        clock.setInstant(Instant.parse("2026-12-31T23:59:00Z"));
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("Rollover", "key-" + UUID.randomUUID(), 2);
        String decemberKey = UUID.randomUUID().toString();

        AdmitResponse december = client.admit(tenant.apiKey(), decemberKey, "api_calls", 1)
                .as(objectMapper, AdmitResponse.class);
        assertThat(december.periodStart()).isEqualTo("2026-12-01T00:00:00Z");

        clock.setInstant(Instant.parse("2027-01-01T00:00:00Z"));
        AdmitHttpClient.HttpResult januaryResult = client.admit(
                tenant.apiKey(),
                UUID.randomUUID().toString(),
                "api_calls",
                1
        );
        AdmitHttpClient.HttpResult replay = client.admit(tenant.apiKey(), decemberKey, "api_calls", 1);
        AdmitResponse january = januaryResult.as(objectMapper, AdmitResponse.class);
        AdmitResponse replayBody = replay.as(objectMapper, AdmitResponse.class);

        assertThat(januaryResult.status()).isEqualTo(200);
        assertThat(january.periodStart()).isEqualTo("2027-01-01T00:00:00Z");
        assertThat(january.usedUnits()).isEqualTo(1);
        assertThat(replayBody).isEqualTo(december);
        assertThat(replay.replayedHeader()).isEqualTo("true");
    }

    @TestConfiguration
    static class ClockOverride {
        @Bean
        @Primary
        MutableClock clock() {
            return new MutableClock(Instant.parse("2026-12-31T23:59:00Z"));
        }
    }
}
