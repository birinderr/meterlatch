package com.meterlatch.enforcement;

import com.meterlatch.admission.AdmissionCommitGuard;
import com.meterlatch.ratelimit.RateLimitDecision;
import com.meterlatch.ratelimit.RateLimiterUnavailableException;
import com.meterlatch.ratelimit.RedisRateLimiter;
import com.meterlatch.support.AdmitHttpClient.HttpResult;
import com.meterlatch.support.DeveloperApp;
import com.meterlatch.support.MutableClock;
import com.meterlatch.support.Operator;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static com.meterlatch.support.Operator.assignment;
import static com.meterlatch.support.Operator.limit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Failures placed at exact moments: at midnight, before commit, and while the rate limiter is down. */
@Import(MonthChangeRaceIT.ClockOverride.class)
class MonthChangeRaceIT extends PostgresIntegrationTest {

    private static final Instant LAST_MOMENT = Instant.parse("2026-12-31T23:59:59.999Z");
    private static final Instant NEW_YEAR = Instant.parse("2027-01-01T00:00:00Z");
    private static final RateLimitDecision ALLOWED = new RateLimitDecision(true, 1, NEW_YEAR.getEpochSecond());

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private RedisRateLimiter rateLimiter;

    @MockitoBean
    private AdmissionCommitGuard commitGuard;

    private String project;
    private UUID projectId;
    private DeveloperApp app;

    @BeforeEach
    void setUp() {
        clock.setInstant(LAST_MOMENT);
        when(rateLimiter.check(any(), any(), anyInt(), anyInt())).thenReturn(ALLOWED);
        Operator owner = Operator.register(mapper, port);
        project = owner.createProject();
        owner.createMeter(project, "api_calls");
        String free = owner.publishedVersion(project, "free", limit("api_calls", 3, 10));
        String pro = owner.publishedVersion(project, "pro", limit("api_calls", 50, 500));
        String customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(free, "CURRENT")));
        owner.ok(owner.post(customer + "/assignments", assignment(pro, "NEXT")));
        projectId = ProjectUsageCounts.projectId(project);
        app = new DeveloperApp(mapper, port, owner.createKey(project, "\"ADMIT\"").secret());
    }

    @Test
    void aRequestThatCrossesMidnightIsCheckedAgainUnderTheNewPlan() {
        when(rateLimiter.check(eq(projectId), any(), anyInt(), anyInt())).thenAnswer(call -> {
            clock.setInstant(NEW_YEAR);
            return ALLOWED;
        });

        JsonNode receipt = app.ok(app.admit("customer-1", "api_calls", 1));

        assertThat(receipt.get("quotaLimit").asLong()).isEqualTo(50);
        assertThat(receipt.get("periodStart").asString()).isEqualTo("2027-01-01T00:00:00Z");
        verify(rateLimiter, times(1)).check(eq(projectId), any(), eq(10), anyInt());
        verify(rateLimiter, times(1)).check(eq(projectId), any(), eq(500), anyInt());
        assertThat(counts()).isEqualTo(new ProjectUsageCounts(1, 1, 0, 0, 1));
    }

    @Test
    void aFailureBeforeCommitLeavesNothingBehindAndTheRetrySucceeds() {
        doThrow(new IllegalStateException("injected failure")).doNothing().when(commitGuard).afterQuotaReserved();

        app.refused(app.admit("customer-1", "api_calls", 1, "operation-1"), 503, "DEPENDENCY_UNAVAILABLE");
        assertThat(counts()).isEqualTo(new ProjectUsageCounts(0, 0, 0, 0, 0));

        assertThat(app.admit("customer-1", "api_calls", 1, "operation-1").replayedHeader()).isNull();
        assertThat(counts()).isEqualTo(new ProjectUsageCounts(1, 1, 0, 0, 1));
    }

    @Test
    void withoutTheRateLimiterNewWorkIsRefusedButEarlierAnswersStillReturn() {
        when(rateLimiter.check(eq(projectId), any(), anyInt(), anyInt()))
                .thenReturn(ALLOWED)
                .thenThrow(new RateLimiterUnavailableException("down", null));
        JsonNode first = app.ok(app.admit("customer-1", "api_calls", 1, "operation-1"));

        app.refused(app.admit("customer-1", "api_calls", 1, "operation-2"), 503, "DEPENDENCY_UNAVAILABLE");
        assertThat(app.ok(app.admit("customer-1", "api_calls", 1, "operation-1"))).isEqualTo(first);
        assertThat(counts().used()).isEqualTo(1);
    }

    @Test
    void aRequestWaitsForACustomerChangeInProgressAndObeysIt() {
        CompletableFuture<HttpResult> request = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.sql("UPDATE control.customers SET status = 'DISABLED' WHERE project_id = :id")
                    .param("id", projectId).update();
            CompletableFuture<HttpResult> sent =
                    CompletableFuture.supplyAsync(() -> app.admit("customer-1", "api_calls", 1));
            assertThatThrownBy(() -> sent.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            return sent;
        });

        app.refused(request.join(), 403, "CUSTOMER_DISABLED");
        assertThat(counts()).isEqualTo(new ProjectUsageCounts(0, 0, 0, 0, 0));
    }

    private ProjectUsageCounts counts() {
        return ProjectUsageCounts.of(jdbc, project);
    }

    @TestConfiguration
    static class ClockOverride {
        @Bean
        @Primary
        MutableClock clock() {
            return new MutableClock(LAST_MOMENT);
        }
    }
}
