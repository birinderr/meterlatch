package com.meterlatch.demo;

import com.meterlatch.support.AdmitHttpClient.HttpResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = {
        "meterlatch.demo.max-active-sessions=3",
        "meterlatch.demo.max-sessions-per-hour=8",
        "meterlatch.demo.max-runs-per-day=1"
})
class DemoLimitsIT extends DemoTestSupport {

    private static final String GLOBAL_KEY = "ml:rl:00000000-0000-0000-0000-000000000000:";

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void startWithNoSessionsOrBudgetUse() {
        jdbcClient.sql("UPDATE admission.tenants SET demo_expires_at = now() WHERE demo_expires_at > now()").update();
        redisTemplate.delete(List.of(GLOBAL_KEY + "demo-sessions", GLOBAL_KEY + "demo-runs"));
    }

    @Test
    void simultaneousVisitorsCannotExceedTheActiveSessionCap() {
        List<Integer> statuses = IntStream.range(0, 8).parallel()
                .mapToObj(visitor -> requestSession("NORMAL").status())
                .toList();

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(3);
        assertThat(statuses).filteredOn(status -> status == 429).hasSize(5);
    }

    @Test
    void hourlySessionBudgetIsSharedByAllVisitors() {
        for (int visitor = 0; visitor < 8; visitor++) {
            requestSession("NORMAL");
        }
        jdbcClient.sql("UPDATE admission.tenants SET demo_expires_at = now() WHERE demo_expires_at > now()").update();

        HttpResult refused = requestSession("NORMAL");

        assertThat(refused.status()).isEqualTo(429);
        assertThat(json(refused).get("code").asString()).isEqualTo("DEMO_LIMIT_REACHED");
        assertThat(refused.retryAfterHeader()).isNotBlank();
    }

    @Test
    void dailyRunBudgetRefusesWithoutUsingUpTheSession() {
        String first = newSession("NORMAL");
        String second = newSession("NORMAL");
        run(first, "{}");

        assertThat(requestRun(second, "{}").status()).isEqualTo(429);
        assertThat(get(second, "/api/v1/usage/decisions").get("total").asInt()).isZero();

        redisTemplate.delete(GLOBAL_KEY + "demo-runs");
        assertThat(run(second, "{}").get("runsRemaining").asInt()).isEqualTo(4);
    }
}
