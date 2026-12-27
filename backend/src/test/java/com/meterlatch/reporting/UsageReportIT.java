package com.meterlatch.reporting;

import com.meterlatch.support.DeveloperApp;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import com.meterlatch.support.ProjectUsageCounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static com.meterlatch.support.Operator.assignment;
import static com.meterlatch.support.Operator.limit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Reports, alerts, repair and history over real usage that travelled through Kafka. */
class UsageReportIT extends PostgresIntegrationTest {

    private static final Duration PATIENCE = Duration.ofSeconds(20);

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcClient jdbc;

    private Operator owner;
    private String project;
    private String customer;
    private String byMeter;
    private DeveloperApp app;

    @BeforeEach
    void setUp() {
        owner = Operator.register(mapper, port);
        project = owner.createProject();
        byMeter = "?meterId=" + owner.createMeter(project, "api_calls");
        String free = owner.publishedVersion(project, "free", limit("api_calls", 10, 1000));
        customer = owner.createCustomer(project, "customer-1");
        String quiet = owner.createCustomer(project, "customer-2");
        owner.createCustomer(project, "no-plan");
        owner.ok(owner.post(customer + "/assignments", assignment(free, "CURRENT")));
        owner.ok(owner.post(quiet + "/assignments", assignment(free, "CURRENT")));
        app = new DeveloperApp(mapper, port, owner.createKey(project, "\"ADMIT\"").secret());
    }

    @Test
    void theDashboardShowsRealUsageAndCatchesUp() {
        app.ok(app.admit("customer-1", "api_calls", 6));
        app.refused(app.admit("customer-1", "api_calls", 5), 429, "QUOTA_EXCEEDED");
        awaitStatus("IN_SYNC", 6);

        JsonNode summary = read("/usage/summary" + byMeter);
        assertThat(summary.get("usedUnits").asLong()).isEqualTo(6);
        assertThat(summary.get("projectedUnits").asLong()).isEqualTo(6);
        assertThat(summary.get("pendingUnits").asLong()).isZero();
        assertThat(summary.get("acceptedRequests").asLong()).isEqualTo(1);
        assertThat(summary.get("refusedRequests").asLong()).isEqualTo(1);
        JsonNode customers = summary.get("customers");
        assertThat(customers.get("total").asLong()).as("customers whose plan has the meter").isEqualTo(2);
        assertThat(customers.get("items").get(0).get("externalId").asString()).isEqualTo("customer-1");
        assertThat(customers.get("items").get(1).get("usedUnits").asLong()).isZero();
        assertThat(customers.get("items").get(1).get("quotaLimit").asLong()).isEqualTo(10);

        JsonNode days = read("/usage/daily" + byMeter).get("days");
        assertThat(days).hasSize(30);
        assertThat(days.get(29).get("units").asLong()).isEqualTo(6);
        assertThat(days.get(0).get("units").asLong()).isZero();

        JsonNode allowance = owner.ok(owner.get(customer + "/usage")).get("meters");
        assertThat(allowance).hasSize(1);
        assertThat(allowance.get(0).get("usedUnits").asLong()).isEqualTo(6);
    }

    @Test
    void requestsCanBeFilteredAndShowHowFarTheyTravelled() {
        app.ok(app.admit("customer-1", "api_calls", 10, "operation-1"));
        app.refused(app.admit("customer-1", "api_calls", 1, "operation-2"), 429, "QUOTA_EXCEEDED");
        awaitStatus("IN_SYNC", 10);

        JsonNode all = read("/usage/decisions" + byMeter);
        JsonNode accepted = read("/usage/decisions?status=ACCEPTED");

        assertThat(all.get("total").asLong()).isEqualTo(2);
        assertThat(all.get("items").get(0).get("operationId").asString()).isEqualTo("operation-2");
        assertThat(all.get("items").get(0).get("eventId").isNull()).isTrue();
        assertThat(accepted.get("total").asLong()).isEqualTo(1);
        assertThat(accepted.get("items").get(0).get("processedAt").isNull()).isFalse();
        assertThat(read("/usage/decisions?period=2020-01").get("total").asLong()).isZero();
        assertThat(read("/usage/decisions?customerId=" + UUID.randomUUID()).get("total").asLong()).isZero();
    }

    @Test
    void alertsAppearOnceAndCanBeMarkedRead() {
        app.ok(app.admit("customer-1", "api_calls", 10));
        awaitStatus("IN_SYNC", 10);

        JsonNode unread = read("/alerts?unread=true");
        assertThat(unread.get("total").asLong()).isEqualTo(2);
        assertThat(unread.get("items").get(0).get("threshold").asInt()).isEqualTo(100);
        assertThat(unread.get("items").get(0).get("customerId").asString()).isEqualTo("customer-1");

        String path = project + "/alerts/" + Operator.id(unread.get("items").get(0)) + "/read";
        assertThat(owner.post(path, "").status()).isEqualTo(204);
        assertThat(owner.post(path, "").status()).isEqualTo(204);

        assertThat(read("/alerts?unread=true").get("total").asLong()).isEqualTo(1);
        assertThat(read("/alerts").get("total").asLong()).isEqualTo(2);
        owner.refused(owner.post(project + "/alerts/" + UUID.randomUUID() + "/read", ""), 404, "NOT_FOUND");
    }

    @Test
    void aLostEventIsFoundAndSentAgainWithoutChargingTwice() {
        app.ok(app.admit("customer-1", "api_calls", 4));
        awaitStatus("IN_SYNC", 4);
        awaitPublished();
        for (String table : List.of("project_usage_ledger", "project_usage_projection", "project_daily_usage")) {
            assertThat(change("DELETE FROM metering." + table + " WHERE project_id = :id")).isEqualTo(1);
        }

        awaitStatus("OVERDUE", 0);
        assertThat(read("/usage/summary" + byMeter).get("pendingUnits").asLong()).isEqualTo(4);
        JsonNode report = read("/reconciliation" + byMeter);
        assertThat(report.get("missingEvents").asLong()).isEqualTo(1);
        String replay = project + "/reconciliation/"
                + report.get("oldestMissing").get(0).get("eventId").asString() + "/replay";
        assertThat(owner.ok(owner.post(replay, "")).get("status").asString()).isEqualTo("QUEUED");

        awaitStatus("IN_SYNC", 4);
        assertThat(owner.ok(owner.post(replay, "")).get("status").asString()).isEqualTo("ALREADY_COUNTED");
        assertThat(ProjectUsageCounts.of(jdbc, project)).isEqualTo(new ProjectUsageCounts(4, 1, 0, 0, 2));
        assertThat(jdbc.sql("SELECT COUNT(DISTINCT payload) FROM admission.outbox WHERE project_id = :id")
                .param("id", ProjectUsageCounts.projectId(project)).query(Long.class).single())
                .as("the event sent again is identical").isEqualTo(1);
        JsonNode latest = read("/audit").get("items").get(0);
        assertThat(latest.get("action").asString()).isEqualTo("EVENT_REPLAYED");
        assertThat(latest.get("actor").asString()).isEqualTo(owner.email());
    }

    @Test
    void oppositeErrorsForTwoCustomersAreStillAMismatch() {
        app.ok(app.admit("customer-1", "api_calls", 3));
        app.ok(app.admit("customer-2", "api_calls", 3));
        awaitStatus("IN_SYNC", 6);
        String shift = "UPDATE metering.project_usage_projection SET total_units = total_units %s "
                + "WHERE project_id = :id AND customer_id = (SELECT id FROM control.customers "
                + "WHERE project_id = :id AND external_id = '%s')";
        change(shift.formatted("+ 1", "customer-1"));
        change(shift.formatted("- 1", "customer-2"));

        JsonNode report = read("/reconciliation" + byMeter);

        assertThat(report.get("status").asString()).isEqualTo("MISMATCH");
        assertThat(report.get("totals").get("mismatchedCustomers").asLong()).isEqualTo(2);
        assertThat(report.get("totals").get("projectedUnits").asLong()).isEqualTo(6);
    }

    @Test
    void theDailyTotalsAreCheckedToo() {
        app.ok(app.admit("customer-1", "api_calls", 3));
        awaitStatus("IN_SYNC", 3);

        change("UPDATE metering.project_daily_usage SET total_units = total_units + 1 WHERE project_id = :id");

        assertThat(read("/reconciliation" + byMeter).get("status").asString()).isEqualTo("MISMATCH");
    }

    @Test
    void otherPeopleSeeNothingAndViewersCannotChangeAnything() {
        app.ok(app.admit("customer-1", "api_calls", 10));
        awaitStatus("IN_SYNC", 10);
        String eventId = read("/usage/decisions").get("items").get(0).get("eventId").asString();
        String alertId = Operator.id(read("/alerts").get("items").get(0));
        Operator stranger = Operator.register(mapper, port);
        List<String> pages = List.of(
                project + "/usage/summary" + byMeter, project + "/usage/daily" + byMeter,
                project + "/usage/decisions", project + "/reconciliation" + byMeter,
                project + "/alerts", project + "/audit", customer + "/usage");
        List<String> changes = List.of(
                project + "/reconciliation/" + eventId + "/replay", project + "/alerts/" + alertId + "/read");

        pages.forEach(path -> stranger.refused(stranger.get(path), 404, "NOT_FOUND"));
        changes.forEach(path -> stranger.refused(stranger.post(path, ""), 404, "NOT_FOUND"));

        jdbc.sql("""
                        INSERT INTO control.workspace_memberships (workspace_id, user_id, role, created_at)
                        SELECT p.workspace_id, u.id, 'VIEWER', now() FROM control.projects p, control.users u
                        WHERE p.id = :id AND u.email = :email
                        """)
                .param("id", ProjectUsageCounts.projectId(project)).param("email", stranger.email()).update();
        pages.forEach(path -> stranger.ok(stranger.get(path)));
        changes.forEach(path -> stranger.refused(stranger.post(path, ""), 403, "FORBIDDEN"));
    }

    @Test
    void anotherProjectsMetersAndEventsAreNotFound() {
        app.ok(app.admit("customer-1", "api_calls", 1));
        String eventId = read("/usage/decisions").get("items").get(0).get("eventId").asString();
        String other = owner.createProject();

        owner.refused(owner.get(other + "/usage/summary" + byMeter), 404, "NOT_FOUND");
        owner.refused(owner.get(other + "/usage/daily" + byMeter), 404, "NOT_FOUND");
        owner.refused(owner.get(other + "/reconciliation" + byMeter), 404, "NOT_FOUND");
        owner.refused(owner.post(other + "/reconciliation/" + eventId + "/replay", ""), 404, "NOT_FOUND");
        assertThat(owner.ok(owner.get(other + "/usage/decisions")).get("total").asLong()).isZero();
    }

    @Test
    void badFiltersAreRefused() {
        for (String path : List.of(
                "/usage/summary", "/usage/summary?meterId=x", "/usage/summary" + byMeter + "&period=December",
                "/usage/summary" + byMeter + "&size=101", "/usage/daily" + byMeter + "&from=yesterday",
                "/usage/daily" + byMeter + "&from=2026-01-01&to=2026-12-31",
                "/usage/daily" + byMeter + "&from=2026-02-01&to=2026-01-01", "/usage/decisions?status=LOST")) {
            owner.refused(owner.get(project + path), 400, "INVALID_REQUEST");
        }
    }

    private JsonNode read(String path) {
        return owner.ok(owner.get(project + path));
    }

    private void awaitStatus(String status, long ledgerUnits) {
        await().atMost(PATIENCE).untilAsserted(() -> {
            JsonNode report = read("/reconciliation" + byMeter);
            assertThat(report.get("status").asString()).isEqualTo(status);
            assertThat(report.get("totals").get("ledgerUnits").asLong()).isEqualTo(ledgerUnits);
        });
    }

    /** The relay marks an event as sent just after Kafka has it, so the consumer can be first. */
    private void awaitPublished() {
        await().atMost(PATIENCE).until(() -> jdbc.sql(
                        "SELECT COUNT(*) FROM admission.outbox WHERE project_id = :id AND state <> 'PUBLISHED'")
                .param("id", ProjectUsageCounts.projectId(project)).query(Long.class).single() == 0);
    }

    private int change(String sql) {
        return jdbc.sql(sql).param("id", ProjectUsageCounts.projectId(project)).update();
    }
}
