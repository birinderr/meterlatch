package com.meterlatch.reconciliation;

import com.meterlatch.admission.AdmitResponse;
import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class ReconciliationIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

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
    void replayOfAnAlreadyQueuedEventIsTenantScopedAndDoesNotEnqueueTwice() {
        AdmissionFixture.SeededTenant owner = fixture.createTenant("RepairOwner", "key-" + UUID.randomUUID(), 100);
        AdmissionFixture.SeededTenant other = fixture.createTenant("RepairOther", "key-" + UUID.randomUUID(), 100);
        pauseKafka();

        AdmitHttpClient.HttpResult admitted = admitClient.admit(
                owner.apiKey(),
                UUID.randomUUID().toString(),
                "api_calls",
                1
        );
        assertThat(admitted.status()).isEqualTo(200);
        AdmitResponse receipt = admitted.as(objectMapper, AdmitResponse.class);

        ReconciliationService.ReconciliationSnapshot pending = apiClient.read(
                apiClient.get(owner.apiKey(), "/api/v1/reconciliation"),
                ReconciliationService.ReconciliationSnapshot.class
        );
        assertThat(pending.status()).isEqualTo("PENDING");
        assertThat(pending.missingEvents()).extracting(ReconciliationService.MissingEventView::eventId)
                .contains(receipt.eventId());

        AdmitHttpClient.HttpResult stolen = apiClient.post(
                other.apiKey(),
                "/api/v1/reconciliation/" + receipt.eventId() + "/replay"
        );
        assertThat(stolen.status()).isEqualTo(404);

        AdmitHttpClient.HttpResult replay = apiClient.post(
                owner.apiKey(),
                "/api/v1/reconciliation/" + receipt.eventId() + "/replay"
        );
        assertThat(replay.status()).isEqualTo(202);
        assertThat(fixture.counts(owner.tenantId()).outbox()).isEqualTo(1);

        unpauseKafka();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            ReconciliationService.ReconciliationSnapshot snapshot = apiClient.read(
                    apiClient.get(owner.apiKey(), "/api/v1/reconciliation"),
                    ReconciliationService.ReconciliationSnapshot.class
            );
            assertThat(snapshot.status()).isEqualTo("IN_SYNC");
            assertThat(snapshot.ledgerUnits()).isEqualTo(1);
            assertThat(snapshot.projectedUnits()).isEqualTo(1);
        });

        AdmitHttpClient.HttpResult secondReplay = apiClient.post(
                owner.apiKey(),
                "/api/v1/reconciliation/" + receipt.eventId() + "/replay"
        );
        assertThat(secondReplay.status()).isEqualTo(200);
        ReconciliationService.ReplayResult noOp = apiClient.read(secondReplay, ReconciliationService.ReplayResult.class);
        assertThat(noOp.status()).isEqualTo("NO_OP");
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
