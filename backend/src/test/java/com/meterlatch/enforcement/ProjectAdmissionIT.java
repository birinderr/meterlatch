package com.meterlatch.enforcement;

import com.meterlatch.support.AdmitHttpClient.HttpResult;
import com.meterlatch.support.DeveloperApp;
import com.meterlatch.support.MutableClock;
import com.meterlatch.support.Operator;
import com.meterlatch.support.Operator.ProjectKey;
import com.meterlatch.support.PostgresIntegrationTest;
import com.meterlatch.support.ProjectUsageCounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static com.meterlatch.support.Operator.assignment;
import static com.meterlatch.support.Operator.limit;
import static org.assertj.core.api.Assertions.assertThat;

@Import(ProjectAdmissionIT.ClockOverride.class)
class ProjectAdmissionIT extends PostgresIntegrationTest {

    private static final Instant MID_DECEMBER = Instant.parse("2026-12-15T10:00:00Z");
    private static final Instant NEW_YEAR = Instant.parse("2027-01-01T00:00:00Z");
    private static final String BOTH = "\"ADMIT\",\"READ\"";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcClient jdbc;

    private Operator owner;
    private String project;
    private String customer;
    private String free;
    private ProjectKey key;
    private DeveloperApp app;

    @BeforeEach
    void setUp() {
        clock.setInstant(MID_DECEMBER);
        owner = Operator.register(mapper, port);
        project = owner.createProject();
        owner.createMeter(project, "api_calls");
        free = owner.publishedVersion(project, "free", limit("api_calls", 3, 1000));
        customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(free, "CURRENT")));
        key = owner.createKey(project, BOTH);
        app = new DeveloperApp(mapper, port, key.secret());
    }

    @Test
    void usageIsAcceptedUntilTheQuotaAndThenRefused() {
        JsonNode first = app.ok(app.admit("customer-1", "api_calls", 1));
        assertThat(first.get("decision").asString()).isEqualTo("ACCEPTED");
        assertThat(first.get("customerId").asString()).isEqualTo("customer-1");
        assertThat(first.get("remainingUnits").asLong()).isEqualTo(2);
        assertThat(first.get("periodEnd").asString()).isEqualTo("2027-01-01T00:00:00Z");

        app.refused(app.admit("customer-1", "api_calls", 3), 429, "QUOTA_EXCEEDED");
        app.ok(app.admit("customer-1", "api_calls", 2));
        HttpResult over = app.admit("customer-1", "api_calls", 1);

        app.refused(over, 429, "QUOTA_EXCEEDED");
        assertThat(over.retryAfterHeader()).isNotBlank();
        assertThat(counts()).isEqualTo(new ProjectUsageCounts(3, 2, 2, 0, 2));
    }

    @Test
    void repeatingAnOperationReturnsTheFirstAnswerWithoutUsingMore() {
        HttpResult first = app.admit("customer-1", "api_calls", 1, "operation-1");
        HttpResult again = app.admit("customer-1", "api_calls", 1, "operation-1");

        assertThat(app.ok(again)).isEqualTo(app.ok(first));
        assertThat(first.replayedHeader()).isNull();
        assertThat(again.replayedHeader()).isEqualTo("true");
        app.refused(app.admit("customer-1", "api_calls", 2, "operation-1"), 409, "IDEMPOTENCY_CONFLICT");
        assertThat(counts()).isEqualTo(new ProjectUsageCounts(1, 1, 0, 0, 1));
    }

    @Test
    void aRefusalIsAlsoRemembered() {
        app.ok(app.admit("customer-1", "api_calls", 3));
        app.refused(app.admit("customer-1", "api_calls", 1, "operation-1"), 429, "QUOTA_EXCEEDED");

        HttpResult again = app.admit("customer-1", "api_calls", 1, "operation-1");

        app.refused(again, 429, "QUOTA_EXCEEDED");
        assertThat(again.replayedHeader()).isEqualTo("true");
        assertThat(counts().refused()).isEqualTo(1);
    }

    @Test
    void aReplaySurvivesKeyRotationAndAPlanChange() {
        String pro = owner.publishedVersion(project, "pro", limit("api_calls", 50, 1000));
        JsonNode original = app.ok(app.admit("customer-1", "api_calls", 1, "operation-1"));
        DeveloperApp rotated = new DeveloperApp(mapper, port, owner.createKey(project, BOTH).secret());
        owner.ok(owner.post(key.path() + "/revoke", ""));
        owner.ok(owner.post(customer + "/assignments", assignment(pro, "NEXT")));
        clock.setInstant(NEW_YEAR);

        assertThat(rotated.ok(rotated.admit("customer-1", "api_calls", 1, "operation-1"))).isEqualTo(original);
        assertThat(rotated.ok(rotated.admit("customer-1", "api_calls", 1)).get("quotaLimit").asLong()).isEqualTo(50);
    }

    @Test
    void aNewMonthStartsAtZeroWithTheScheduledPlan() {
        String pro = owner.publishedVersion(project, "pro", limit("api_calls", 50, 1000));
        app.ok(app.admit("customer-1", "api_calls", 3));
        owner.ok(owner.post(customer + "/assignments", assignment(pro, "NEXT")));

        clock.setInstant(NEW_YEAR.minusMillis(1));
        app.refused(app.admit("customer-1", "api_calls", 1), 429, "QUOTA_EXCEEDED");

        clock.setInstant(NEW_YEAR);
        JsonNode january = app.ok(app.admit("customer-1", "api_calls", 1));
        assertThat(january.get("usedUnits").asLong()).isEqualTo(1);
        assertThat(january.get("quotaLimit").asLong()).isEqualTo(50);
        assertThat(january.get("periodStart").asString()).isEqualTo("2027-01-01T00:00:00Z");
    }

    @Test
    void eachMissingPieceHasItsOwnError() {
        owner.createMeter(project, "exports");
        owner.createCustomer(project, "no-plan");

        app.refused(app.admit("nobody", "api_calls", 1), 404, "CUSTOMER_NOT_FOUND");
        app.refused(app.admit("customer-1", "nothing", 1), 404, "METER_NOT_FOUND");
        app.refused(app.admit("no-plan", "api_calls", 1), 403, "NO_ACTIVE_PLAN");
        app.refused(app.admit("customer-1", "exports", 1), 403, "METER_NOT_ENTITLED");

        owner.ok(owner.patch(customer, "{\"disabled\":true}"));
        app.refused(app.admit("customer-1", "api_calls", 1), 403, "CUSTOMER_DISABLED");
        owner.ok(owner.patch(project, "{\"archived\":true}"));
        app.refused(app.admit("customer-1", "api_calls", 1), 403, "PROJECT_ARCHIVED");
        assertThat(counts()).isEqualTo(new ProjectUsageCounts(0, 0, 0, 0, 0));
    }

    @Test
    void badRequestsAreRefusedBeforeAnythingIsCounted() {
        app.refused(app.admit("customer-1", "api_calls", 0), 400, "INVALID_REQUEST");
        app.refused(app.admit("customer-1", "api_calls", 1001), 400, "INVALID_REQUEST");
        app.refused(app.admit("customer-1", "api_calls", 1, "short"), 400, "INVALID_REQUEST");
        app.refused(app.admit("customer-1", "api_calls", 1, "has a space"), 400, "INVALID_REQUEST");
        app.refused(app.admitRaw("{\"customerId\":\"customer-1\",\"meterKey\":\"api_calls\",\"units\":1}", null),
                400, "INVALID_REQUEST");
        app.refused(app.admitRaw("{\"customerId\":\"customer-1\",\"meterKey\":\"api_calls\"}", "operation-1"),
                400, "INVALID_REQUEST");
        assertThat(counts()).isEqualTo(new ProjectUsageCounts(0, 0, 0, 0, 0));
    }

    @Test
    void theShortWindowLimitUsesNoQuotaAndTheSameOperationCanBeRetried() {
        String slow = owner.publishedVersion(project, "slow", limit("api_calls", 100, 2));
        String second = owner.createCustomer(project, "customer-2");
        owner.ok(owner.post(second + "/assignments", assignment(slow, "CURRENT")));
        app.ok(app.admit("customer-2", "api_calls", 1, "operation-1"));
        app.ok(app.admit("customer-2", "api_calls", 1, "operation-2"));

        HttpResult limited = app.admit("customer-2", "api_calls", 1, "operation-3");

        app.refused(limited, 429, "RATE_LIMITED");
        assertThat(limited.retryAfterHeader()).isNotBlank();
        assertThat(app.admit("customer-2", "api_calls", 1, "operation-1").replayedHeader()).isEqualTo("true");
        app.ok(app.admit("customer-1", "api_calls", 1));
        assertThat(counts()).as("nothing stored for the limited call")
                .isEqualTo(new ProjectUsageCounts(3, 3, 0, 0, 3));
    }

    @Test
    void theSameCustomerIdInAnotherProjectIsSomeoneElse() {
        String other = owner.createProject();
        owner.createMeter(other, "api_calls");
        String version = owner.publishedVersion(other, "free", limit("api_calls", 10, 1000));
        String twin = owner.createCustomer(other, "customer-1");
        owner.ok(owner.post(twin + "/assignments", assignment(version, "CURRENT")));
        DeveloperApp otherApp = new DeveloperApp(mapper, port, owner.createKey(other, BOTH).secret());

        app.ok(app.admit("customer-1", "api_calls", 3, "operation-1"));
        JsonNode theirs = otherApp.ok(otherApp.admit("customer-1", "api_calls", 2, "operation-1"));

        assertThat(theirs.get("usedUnits").asLong()).isEqualTo(2);
        assertThat(theirs.get("quotaLimit").asLong()).isEqualTo(10);
        assertThat(ProjectUsageCounts.of(jdbc, other).used()).isEqualTo(2);
        assertThat(counts().used()).isEqualTo(3);
    }

    @Test
    void theAllowanceIsReadableBeforeAndAfterUse() {
        JsonNode before = app.ok(app.allowance("customer-1", "api_calls"));
        assertThat(before.get("usedUnits").asLong()).isZero();
        assertThat(before.get("remainingUnits").asLong()).isEqualTo(3);

        app.ok(app.admit("customer-1", "api_calls", 2));

        JsonNode after = app.ok(app.allowance("customer-1", "api_calls"));
        assertThat(after.get("usedUnits").asLong()).isEqualTo(2);
        assertThat(after.get("remainingUnits").asLong()).isEqualTo(1);
        app.refused(app.allowance("nobody", "api_calls"), 404, "CUSTOMER_NOT_FOUND");
    }

    @Test
    void outgoingEventsCarryNoKeyAndNoCustomerName() {
        app.ok(app.admit("customer-1", "api_calls", 1));

        String payload = jdbc.sql("SELECT payload::text FROM admission.outbox WHERE project_id = :id")
                .param("id", UUID.fromString(project.substring(project.lastIndexOf('/') + 1)))
                .query(String.class).single();

        JsonNode event = mapper.readTree(payload);
        assertThat(event.get("schemaVersion").asInt()).isEqualTo(2);
        assertThat(event.get("planVersionId").asString()).isEqualTo(free);
        assertThat(payload).doesNotContain("customer-1").doesNotContain("mlk_");
    }

    private ProjectUsageCounts counts() {
        return ProjectUsageCounts.of(jdbc, project);
    }

    @TestConfiguration
    static class ClockOverride {
        @Bean
        @Primary
        MutableClock clock() {
            return new MutableClock(MID_DECEMBER);
        }
    }
}
