package com.meterlatch.demo;

import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.ratelimit.RateLimitDecision;
import com.meterlatch.ratelimit.RateLimiterUnavailableException;
import com.meterlatch.ratelimit.RedisRateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.UUID;

/** Demo-wide allowances shared by all visitors. Fails closed when Redis is unavailable. */
@Component
@DemoEnabled
public class DemoBudget {

    private static final UUID GLOBAL = new UUID(0L, 0L);
    private static final int HOUR_SECONDS = 3_600;
    private static final int DAY_SECONDS = 86_400;

    private final DemoProperties properties;
    private final RedisRateLimiter rateLimiter;
    private final Clock clock;

    public DemoBudget(DemoProperties properties, RedisRateLimiter rateLimiter, Clock clock) {
        this.properties = properties;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    public void takeSession() {
        take("demo-sessions", properties.maxSessionsPerHour(), HOUR_SECONDS);
    }

    public void takeRun() {
        take("demo-runs", properties.maxRunsPerDay(), DAY_SECONDS);
    }

    private void take(String bucket, int limit, int windowSeconds) {
        RateLimitDecision decision;
        try {
            decision = rateLimiter.check(GLOBAL, bucket, limit, windowSeconds);
        } catch (RateLimiterUnavailableException ex) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.DEPENDENCY_UNAVAILABLE,
                    "The live demo is temporarily unavailable"
            );
        }
        if (!decision.allowed()) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ErrorCodes.DEMO_LIMIT_REACHED,
                    "The shared demo budget is used up; try again later",
                    RedisRateLimiter.retryAfterSeconds(decision.resetAtEpochSeconds(), clock.instant()),
                    RedisRateLimiter.resetAtIso(decision.resetAtEpochSeconds())
            );
        }
    }
}
