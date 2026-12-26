package com.meterlatch.demo;

import com.meterlatch.common.ApiException;
import com.meterlatch.ratelimit.RateLimiterUnavailableException;
import com.meterlatch.ratelimit.RedisRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DemoBudgetTest {

    @Test
    void failsClosedWhenRedisIsUnavailable() {
        RedisRateLimiter limiter = mock(RedisRateLimiter.class);
        when(limiter.check(any(), anyString(), anyInt(), anyInt()))
                .thenThrow(new RateLimiterUnavailableException("down", null));
        DemoProperties properties = new DemoProperties(true, 30, 50, 60, 5, 300, 2, 6, 20, 60, 60, 5, 20);
        DemoBudget budget = new DemoBudget(properties, limiter, Clock.systemUTC());

        assertThatThrownBy(budget::takeSession)
                .isInstanceOfSatisfying(ApiException.class, ex -> org.assertj.core.api.Assertions
                        .assertThat(ex.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(budget::takeRun).isInstanceOf(ApiException.class);
    }
}
