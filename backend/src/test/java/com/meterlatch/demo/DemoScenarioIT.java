package com.meterlatch.demo;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

class DemoScenarioIT extends DemoTestSupport {

    @Test
    void normalRunIsMeteredAndTheProjectionCatchesUp() {
        String token = newSession("NORMAL");

        JsonNode result = run(token, "{\"requests\":4,\"units\":3}");

        assertThat(result.get("accepted").asInt()).isEqualTo(4);
        assertThat(result.get("failed").asInt()).isZero();
        assertThat(result.get("runsRemaining").asInt()).isEqualTo(4);
        assertThat(result.get("observations")).hasSize(4);
        awaitInSync(token, 12);
    }

    @Test
    void concurrentBurstNeverExceedsTheHardQuota() {
        String token = newSession("QUOTA");

        JsonNode result = run(token, "{\"requests\":100,\"units\":1}");

        assertThat(result.get("accepted").asInt()).isEqualTo(30);
        assertThat(result.get("quotaRejected").asInt()).isEqualTo(70);
        assertThat(result.get("rateLimited").asInt()).isZero();
        JsonNode summary = get(token, "/api/v1/usage/summary");
        assertThat(summary.get("acceptedUnits").asInt()).isEqualTo(30);
        assertThat(summary.get("remainingUnits").asInt()).isZero();
        awaitInSync(token, 30);
    }

    @Test
    void repeatedKeyReplaysAndAChangedBodyConflicts() {
        String token = newSession("IDEMPOTENCY");

        JsonNode result = run(token, "{\"units\":10}");
        JsonNode first = result.get("observations").get(0);
        JsonNode repeat = result.get("observations").get(1);
        JsonNode changed = result.get("observations").get(2);

        assertThat(first.get("httpStatus").asInt()).isEqualTo(200);
        assertThat(repeat.get("httpStatus").asInt()).isEqualTo(200);
        assertThat(repeat.get("replayed").asBoolean()).isTrue();
        assertThat(repeat.get("eventId").asString()).isEqualTo(first.get("eventId").asString());
        assertThat(changed.get("httpStatus").asInt()).isEqualTo(409);
        assertThat(changed.get("units").asInt()).isEqualTo(11);
        assertThat(result.get("accepted").asInt()).isEqualTo(1);
        assertThat(result.get("replayed").asInt()).isEqualTo(1);
        assertThat(result.get("conflicts").asInt()).isEqualTo(1);
        assertThat(get(token, "/api/v1/usage/summary").get("acceptedUnits").asInt()).isEqualTo(10);
    }

    @Test
    void burstIsRateLimitedWithoutSpendingQuota() {
        String token = newSession("RATE_LIMIT");

        JsonNode result = run(token, "{\"requests\":50,\"units\":1}");
        int accepted = result.get("accepted").asInt();

        // The burst may straddle one window boundary, which allows at most two windows of 10.
        assertThat(accepted).isIn(10, 20);
        assertThat(result.get("rateLimited").asInt()).isEqualTo(50 - accepted);
        assertThat(result.get("quotaRejected").asInt()).isZero();
        assertThat(StreamSupport.stream(result.get("observations").spliterator(), false)
                .filter(observation -> "RATE_LIMITED".equals(observation.get("code").asString()))
                .allMatch(observation -> observation.get("retryAfterSeconds").asInt() >= 1)).isTrue();
        assertThat(get(token, "/api/v1/usage/summary").get("acceptedUnits").asInt()).isEqualTo(accepted);
    }

    @Test
    void delayedEventStaysPendingUntilItsOwnerReleasesIt() {
        String token = newSession("DELAYED");
        String stranger = newSession("DELAYED");

        JsonNode result = run(token, "{\"units\":7}");
        String eventId = result.get("observations").get(0).get("eventId").asString();
        String release = "/api/v1/demo/events/" + eventId + "/release";

        JsonNode held = get(token, "/api/v1/reconciliation");
        assertThat(held.get("status").asString()).isEqualTo("PENDING");
        assertThat(held.get("quotaUsedUnits").asInt()).isEqualTo(7);
        assertThat(held.get("ledgerUnits").asInt()).isZero();
        assertThat(held.get("missingEvents").get(0).get("eventId").asString()).isEqualTo(eventId);
        assertThat(api.post(stranger, release).status()).isEqualTo(404);

        assertThat(json(api.post(token, release)).get("status").asString()).isEqualTo("RELEASED");
        awaitInSync(token, 7);
        assertThat(json(api.post(token, release)).get("status").asString()).isEqualTo("ALREADY_RELEASED");
        assertThat(json(api.post(token, "/api/v1/reconciliation/" + eventId + "/replay")).get("status").asString())
                .isEqualTo("NO_OP");
    }

    private void awaitInSync(String token, int units) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            JsonNode snapshot = get(token, "/api/v1/reconciliation");
            assertThat(snapshot.get("status").asString()).isEqualTo("IN_SYNC");
            assertThat(snapshot.get("quotaUsedUnits").asInt()).isEqualTo(units);
            assertThat(snapshot.get("projectedUnits").asInt()).isEqualTo(units);
        });
    }
}
