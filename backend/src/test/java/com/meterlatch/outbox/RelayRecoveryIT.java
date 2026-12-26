package com.meterlatch.outbox;

import com.meterlatch.admission.AdmitResponse;
import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class RelayRecoveryIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdmissionFixture fixture;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private OutboxRelayRepository relayRepository;

    private AdmitHttpClient admitClient;

    @BeforeEach
    void setUp() {
        admitClient = new AdmitHttpClient(objectMapper, port);
    }

    @Test
    void expiredLeaseAfterCrashIsRepublishedWithoutDoubleCounting() {
        UUID eventId = admitAndAwaitProcessed("RelayCrash");

        // The row a relay leaves behind if it dies after the broker ack but before marking it published.
        lease(eventId, UUID.randomUUID(), "now() - interval '1 minute'");

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(outbox(eventId)).isEqualTo(new OutboxState("PUBLISHED", 2));
            assertThat(count("SELECT COALESCE(SUM(p.duplicate_deliveries), 0) FROM metering.usage_projection p "
                    + "JOIN admission.decisions d ON d.tenant_id = p.tenant_id WHERE d.event_id = :eventId", eventId))
                    .isEqualTo(1);
        });
        assertThat(count("SELECT COUNT(*) FROM metering.usage_ledger WHERE event_id = :eventId", eventId)).isEqualTo(1);
        assertThat(count("SELECT SUM(p.total_units) FROM metering.usage_projection p "
                + "JOIN admission.decisions d ON d.tenant_id = p.tenant_id WHERE d.event_id = :eventId", eventId))
                .isEqualTo(1);
    }

    @Test
    void staleLeaseHolderCannotChangeRowOwnedByAnotherRelay() {
        UUID eventId = admitAndAwaitProcessed("StaleLease");
        UUID currentLease = UUID.randomUUID();
        UUID staleLease = UUID.randomUUID();
        lease(eventId, currentLease, "now() + interval '1 hour'");
        UUID publicationId = jdbcClient.sql("SELECT id FROM admission.outbox WHERE event_id = :eventId")
                .param("eventId", eventId)
                .query(UUID.class)
                .single();

        assertThat(relayRepository.markPublished(publicationId, staleLease, Instant.now())).isFalse();
        relayRepository.reschedule(publicationId, staleLease, Instant.now(), "stale");
        assertThat(outbox(eventId).state()).isEqualTo("LEASED");

        assertThat(relayRepository.markPublished(publicationId, currentLease, Instant.now())).isTrue();
        assertThat(outbox(eventId).state()).isEqualTo("PUBLISHED");
    }

    private UUID admitAndAwaitProcessed(String name) {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant(name, "key-" + UUID.randomUUID(), 100);
        AdmitHttpClient.HttpResult admitted =
                admitClient.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1);
        assertThat(admitted.status()).isEqualTo(200);
        UUID eventId = UUID.fromString(admitted.as(objectMapper, AdmitResponse.class).eventId());
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(outbox(eventId)).isEqualTo(new OutboxState("PUBLISHED", 1));
            assertThat(count("SELECT COUNT(*) FROM metering.usage_ledger WHERE event_id = :eventId", eventId))
                    .isEqualTo(1);
        });
        return eventId;
    }

    private void lease(UUID eventId, UUID leaseToken, String expiresAtSql) {
        jdbcClient.sql("UPDATE admission.outbox SET state = 'LEASED', published_at = NULL, "
                        + "lease_token = :leaseToken, lease_expires_at = " + expiresAtSql + " WHERE event_id = :eventId")
                .param("leaseToken", leaseToken)
                .param("eventId", eventId)
                .update();
    }

    private OutboxState outbox(UUID eventId) {
        return jdbcClient.sql("SELECT state, attempts FROM admission.outbox WHERE event_id = :eventId")
                .param("eventId", eventId)
                .query((rs, rowNum) -> new OutboxState(rs.getString("state"), rs.getInt("attempts")))
                .single();
    }

    private int count(String sql, UUID eventId) {
        return jdbcClient.sql(sql).param("eventId", eventId).query(Integer.class).single();
    }

    private record OutboxState(String state, int attempts) {
    }
}
