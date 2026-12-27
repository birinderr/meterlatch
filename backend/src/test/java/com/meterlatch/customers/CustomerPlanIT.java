package com.meterlatch.customers;

import com.meterlatch.support.MutableClock;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static com.meterlatch.support.Operator.assignment;
import static com.meterlatch.support.Operator.customer;
import static org.assertj.core.api.Assertions.assertThat;

@Import(CustomerPlanIT.ClockOverride.class)
class CustomerPlanIT extends PostgresIntegrationTest {

    private static final Instant MID_DECEMBER = Instant.parse("2026-12-15T10:00:00Z");

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private MutableClock clock;

    private Operator owner;
    private String project;
    private String free;
    private String pro;

    @BeforeEach
    void setUp() {
        clock.setInstant(MID_DECEMBER);
        owner = Operator.register(mapper, port);
        project = owner.createProject();
        owner.createMeter(project, "api_calls");
        free = owner.publishedVersion(project, "free", "api_calls", 100);
        pro = owner.publishedVersion(project, "pro", "api_calls", 1000);
    }

    @Test
    void aNewCustomerGetsAPlanNowAndAChangeWaitsForNextMonth() {
        String customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(free, "CURRENT")));

        owner.refused(
                owner.post(customer + "/assignments", assignment(pro, "CURRENT")), 409, "PLAN_ALREADY_ACTIVE");
        JsonNode planned = owner.ok(owner.post(customer + "/assignments", assignment(pro, "NEXT")));

        assertThat(states(planned)).isEqualTo("pro:SCHEDULED free:ACTIVE");
        assertThat(planned.get(0).get("effectivePeriodStart").asString()).isEqualTo("2027-01-01T00:00:00Z");
        assertThat(planName(owner, customer)).isEqualTo("free");
    }

    @Test
    void theScheduledPlanTakesOverExactlyAtTheStartOfTheMonth() {
        String customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(free, "CURRENT")));
        owner.ok(owner.post(customer + "/assignments", assignment(pro, "NEXT")));

        clock.setInstant(Instant.parse("2026-12-31T23:59:59.999Z"));
        Operator lastMoment = owner.logInAgain();
        assertThat(planName(lastMoment, customer)).isEqualTo("free");

        clock.setInstant(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(planName(lastMoment, customer)).isEqualTo("pro");
        assertThat(states(lastMoment.ok(lastMoment.get(customer + "/assignments"))))
                .isEqualTo("pro:ACTIVE free:PAST");

        clock.setInstant(Instant.parse("2027-03-10T00:00:00Z"));
        assertThat(planName(owner.logInAgain(), customer)).as("a plan carries on until changed").isEqualTo("pro");
    }

    @Test
    void schedulingAgainReplacesTheEarlierChoice() {
        String customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(free, "CURRENT")));
        owner.ok(owner.post(customer + "/assignments", assignment(pro, "NEXT")));

        JsonNode replaced = owner.ok(owner.post(customer + "/assignments", assignment(free, "NEXT")));

        assertThat(states(replaced)).isEqualTo("free:SCHEDULED free:ACTIVE");
    }

    @Test
    void draftsArchivedPlansAndDisabledCustomersCannotBeAssigned() {
        String customer = owner.createCustomer(project, "customer-1");
        String draftPlan = owner.createPlan(project, "draft_only");
        String draftId = Operator.id(owner.ok(owner.get(draftPlan)).get("versions").get(0));
        owner.refused(
                owner.post(customer + "/assignments", assignment(draftId, "CURRENT")), 409, "VERSION_NOT_PUBLISHED");

        owner.ok(owner.post(customer + "/assignments", assignment(pro, "CURRENT")));
        owner.ok(owner.patch(planPath("pro"), "{\"archived\":true}"));
        String late = owner.createCustomer(project, "customer-2");
        owner.refused(owner.post(late + "/assignments", assignment(pro, "CURRENT")), 409, "PLAN_ARCHIVED");
        assertThat(planName(owner, customer)).as("archiving keeps existing customers").isEqualTo("pro");

        owner.ok(owner.patch(late, "{\"disabled\":true}"));
        owner.refused(owner.post(late + "/assignments", assignment(free, "CURRENT")), 409, "CUSTOMER_DISABLED");
    }

    @Test
    void customersAreFoundByLiteralTextAndIdsAreUniquePerProject() {
        owner.createCustomer(project, "team_one");
        owner.createCustomer(project, "teamXone");
        owner.ok(owner.post(project + "/customers", "{\"externalId\":\"c-3\",\"displayName\":\"Big Team\"}"));

        assertThat(total("team")).isEqualTo(3);
        assertThat(total("team_one")).as("underscore is not a wildcard").isEqualTo(1);
        assertThat(total("%25")).as("percent is not a wildcard").isZero();
        owner.refused(owner.post(project + "/customers", customer("c-3")), 409, "ALREADY_EXISTS");
        owner.refused(owner.post(project + "/customers", customer("has space")), 400, "INVALID_REQUEST");
        owner.createCustomer(owner.createProject(), "c-3");
    }

    @Test
    void customerListsArePagedAndBounded() {
        for (int i = 0; i < 3; i++) {
            clock.setInstant(MID_DECEMBER.plusSeconds(i));
            owner.createCustomer(project, "customer-" + i);
        }

        JsonNode second = owner.ok(owner.get(project + "/customers?page=1&size=2"));

        assertThat(second.get("items")).hasSize(1);
        assertThat(second.get("items").get(0).get("externalId").asString()).isEqualTo("customer-2");
        owner.refused(owner.get(project + "/customers?size=101"), 400, "INVALID_REQUEST");
        owner.refused(owner.get(project + "/customers?page=-1"), 400, "INVALID_REQUEST");
    }

    @Test
    void aSessionEndsAfterTwelveHours() {
        clock.setInstant(MID_DECEMBER.plusSeconds(12 * 3600 - 1));
        assertThat(owner.get("/api/v2/auth/me").status()).isEqualTo(200);

        clock.setInstant(MID_DECEMBER.plusSeconds(12 * 3600));
        owner.refused(owner.get("/api/v2/auth/me"), 401, "UNAUTHORIZED");
    }

    private String planPath(String key) {
        for (JsonNode plan : owner.ok(owner.get(project + "/plans")).get("items")) {
            if (key.equals(plan.get("key").asString())) {
                return project + "/plans/" + Operator.id(plan);
            }
        }
        throw new IllegalStateException("No plan " + key);
    }

    private int total(String search) {
        return owner.ok(owner.get(project + "/customers?search=" + search)).get("total").asInt();
    }

    private static String planName(Operator operator, String customer) {
        return operator.ok(operator.get(customer)).get("currentPlanName").asString();
    }

    private static String states(JsonNode assignments) {
        StringBuilder text = new StringBuilder();
        for (JsonNode row : assignments) {
            text.append(row.get("planName").asString()).append(':').append(row.get("state").asString()).append(' ');
        }
        return text.toString().trim();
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
