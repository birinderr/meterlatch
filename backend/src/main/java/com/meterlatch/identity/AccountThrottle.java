package com.meterlatch.identity;

import com.meterlatch.admission.auth.ApiKeyHasher;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.ratelimit.RateLimitDecision;
import com.meterlatch.ratelimit.RateLimiterUnavailableException;
import com.meterlatch.ratelimit.RedisRateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.UUID;

/**
 * Slows password guessing and mass sign-up. Fails closed when Redis is unavailable. There is no
 * per-IP limit, because the client address is only trustworthy behind a known proxy.
 */
@Component
public class AccountThrottle {

    private static final UUID GLOBAL = new UUID(0L, 0L);
    private static final int HOUR_SECONDS = 3_600;

    private final AccountProperties properties;
    private final RedisRateLimiter rateLimiter;
    private final ApiKeyHasher hasher;
    private final Clock clock;

    public AccountThrottle(
            AccountProperties properties,
            RedisRateLimiter rateLimiter,
            ApiKeyHasher hasher,
            Clock clock
    ) {
        this.properties = properties;
        this.rateLimiter = rateLimiter;
        this.hasher = hasher;
        this.clock = clock;
    }

    public void takeLogin(String email) {
        int window = properties.loginWindowSeconds();
        take("login:" + hasher.hash(email), properties.maxLoginAttemptsPerAccount(), window);
        take("login-total", properties.maxLoginAttemptsTotal(), window);
    }

    public void takeRegistration() {
        take("register-total", properties.maxRegistrationsPerHour(), HOUR_SECONDS);
    }

    private void take(String bucket, int limit, int windowSeconds) {
        RateLimitDecision decision;
        try {
            decision = rateLimiter.check(GLOBAL, bucket, limit, windowSeconds);
        } catch (RateLimiterUnavailableException ex) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.DEPENDENCY_UNAVAILABLE,
                    "Sign-in is temporarily unavailable"
            );
        }
        if (!decision.allowed()) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ErrorCodes.RATE_LIMITED,
                    "Too many attempts; try again later",
                    RedisRateLimiter.retryAfterSeconds(decision.resetAtEpochSeconds(), clock.instant()),
                    RedisRateLimiter.resetAtIso(decision.resetAtEpochSeconds())
            );
        }
    }
}
