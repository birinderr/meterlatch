package com.meterlatch.metering;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.DeveloperApp;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import com.meterlatch.support.ProjectUsageCounts;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.meterlatch.support.Operator.assignment;
import static com.meterlatch.support.Operator.limit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Version 1 and version 2 events travel through the same outbox, topic and consumer. */
class ProjectPipelineIT extends PostgresIntegrationTest {

    private static final Duration PATIENCE = Duration.ofSeconds(20);
    private static final String TOPIC = "usage.accepted.v1";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private AdmissionFixture fixture;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    private String project;
    private DeveloperApp app;

    @BeforeEach
    void setUp() {
        Operator owner = Operator.register(mapper, port);
        project = owner.createProject();
        owner.createMeter(project, "api_calls");
        String free = owner.publishedVersion(project, "free", limit("api_calls", 100, 1000));
        String customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(free, "CURRENT")));
        app = new DeveloperApp(mapper, port, owner.createKey(project, "\"ADMIT\",\"READ\"").secret());
    }

    @Test
    void bothKindsOfEventReachTheirOwnTotals() {
        AdmissionFixture.SeededTenant tenant = fixture.createTenant("Mixed", "key-" + UUID.randomUUID(), 100);
        AdmitHttpClient v1 = new AdmitHttpClient(mapper, port);
        for (int i = 0; i < 3; i++) {
            app.ok(app.admit("customer-1", "api_calls", 2));
            assertThat(v1.admit(tenant.apiKey(), UUID.randomUUID().toString(), "api_calls", 1).status()).isEqualTo(200);
        }

        awaitProjected(6);
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(jdbc.sql(
                        "SELECT COALESCE(SUM(total_units), 0) FROM metering.usage_projection WHERE tenant_id = :id")
                .param("id", tenant.tenantId()).query(Long.class).single()).isEqualTo(3));
        assertThat(ledgerRows()).isEqualTo(3);
    }

    @Test
    void redeliveredEventsAreCountedOnce() throws Exception {
        app.ok(app.admit("customer-1", "api_calls", 5));
        awaitProjected(5);
        String payload = payload();

        kafkaTemplate.send(TOPIC, "again", payload).get(10, TimeUnit.SECONDS);
        kafkaTemplate.send(TOPIC, "again", payload).get(10, TimeUnit.SECONDS);

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(projection("duplicate_deliveries")).isEqualTo(2));
        assertThat(projection("total_units")).isEqualTo(5);
        assertThat(projection("event_count")).isEqualTo(1);
        assertThat(ledgerRows()).isEqualTo(1);
    }

    @Test
    void eachThresholdAlertsOnceAndDailyTotalsMatch() throws Exception {
        app.ok(app.admit("customer-1", "api_calls", 79));
        awaitProjected(79);
        assertThat(alerts()).isEmpty();

        app.ok(app.admit("customer-1", "api_calls", 1));
        awaitProjected(80);
        assertThat(alerts()).containsExactly(80);

        app.ok(app.admit("customer-1", "api_calls", 20));
        awaitProjected(100);
        for (String payload : payloads()) {
            kafkaTemplate.send(TOPIC, "again", payload).get(10, TimeUnit.SECONDS);
        }
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(projection("duplicate_deliveries")).isEqualTo(3));

        assertThat(alerts()).containsExactly(80, 100);
        assertThat(jdbc.sql("SELECT SUM(total_units) FROM metering.project_daily_usage WHERE project_id = :id")
                .param("id", ProjectUsageCounts.projectId(project)).query(Long.class).single()).isEqualTo(100);
    }

    @Test
    void alteredForgedAndIncompleteEventsGoToTheDeadLetterTopic() throws Exception {
        app.ok(app.admit("customer-1", "api_calls", 5));
        awaitProjected(5);
        String real = payload();
        JsonNode event = mapper.readTree(real);
        Set<String> bad = Set.of(
                real.replaceFirst("\"units\": ?5", "\"units\":900"),
                real.replaceFirst("\"quotaLimit\": ?100", "\"quotaLimit\":5"),
                real.replace(event.get("eventId").asString(), UUID.randomUUID().toString()),
                real.replace(event.get("customerId").asString(), UUID.randomUUID().toString()),
                "{\"schemaVersion\":2,\"marker\":\"" + UUID.randomUUID() + "\"}"
        );
        assertThat(bad).hasSize(5).doesNotContain(real);

        for (String payload : bad) {
            kafkaTemplate.send(TOPIC, "bad", payload).get(10, TimeUnit.SECONDS);
        }

        assertThat(deadLettered(bad)).isEqualTo(bad);
        assertThat(projection("total_units")).isEqualTo(5);
        assertThat(ledgerRows()).isEqualTo(1);
    }

    private void awaitProjected(long units) {
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(
                app.ok(app.allowance("customer-1", "api_calls")).get("projectedUnits").asLong()).isEqualTo(units));
    }

    private List<Integer> alerts() {
        return jdbc.sql("SELECT threshold FROM metering.usage_alerts WHERE project_id = :id ORDER BY threshold")
                .param("id", ProjectUsageCounts.projectId(project)).query(Integer.class).list();
    }

    private List<String> payloads() {
        return jdbc.sql("SELECT payload::text FROM admission.outbox WHERE project_id = :id")
                .param("id", ProjectUsageCounts.projectId(project)).query(String.class).list();
    }

    private String payload() {
        return jdbc.sql("SELECT payload::text FROM admission.outbox WHERE project_id = :id")
                .param("id", ProjectUsageCounts.projectId(project)).query(String.class).single();
    }

    private long projection(String column) {
        return jdbc.sql("SELECT " + column + " FROM metering.project_usage_projection WHERE project_id = :id")
                .param("id", ProjectUsageCounts.projectId(project)).query(Long.class).single();
    }

    private long ledgerRows() {
        return jdbc.sql("SELECT COUNT(*) FROM metering.project_usage_ledger WHERE project_id = :id")
                .param("id", ProjectUsageCounts.projectId(project)).query(Long.class).single();
    }

    private static Set<String> deadLettered(Set<String> expected) {
        Map<String, Object> settings = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "dlt-assert-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()
        );
        Set<String> found = new HashSet<>();
        long deadline = System.nanoTime() + PATIENCE.toNanos();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(settings)) {
            consumer.subscribe(List.of("usage.accepted.dlt.v1"));
            while (found.size() < expected.size() && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (expected.contains(record.value())) {
                        found.add(record.value());
                    }
                }
            }
        }
        return found;
    }
}
