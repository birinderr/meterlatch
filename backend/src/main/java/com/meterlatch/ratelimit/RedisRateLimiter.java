package com.meterlatch.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RedisRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<List> script;

    public RedisRateLimiter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.script = new DefaultRedisScript<>();
        this.script.setLocation(new ClassPathResource("redis/fixed_window_rate_limit.lua"));
        this.script.setResultType(List.class);
    }

    public RateLimitDecision check(UUID tenantId, String feature, int limit, int windowSeconds) {
        String key = "ml:rl:" + tenantId + ":" + feature;
        try {
            @SuppressWarnings("unchecked")
            List<Object> result = redisTemplate.execute(
                    script,
                    List.of(key),
                    String.valueOf(limit),
                    String.valueOf(windowSeconds)
            );
            if (result == null || result.size() < 3) {
                throw new RateLimiterUnavailableException("Rate limiter returned an empty result", null);
            }
            boolean allowed = asLong(result.get(0)) == 1L;
            int remaining = (int) asLong(result.get(1));
            long resetAt = asLong(result.get(2));
            return new RateLimitDecision(allowed, remaining, resetAt);
        } catch (RateLimiterUnavailableException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Redis rate limiter failed tenantId={} feature={}", tenantId, feature, ex);
            throw new RateLimiterUnavailableException("Rate limiter is unavailable", ex);
        }
    }

    public static int retryAfterSeconds(long resetAtEpochSeconds, Instant now) {
        long delta = resetAtEpochSeconds - now.getEpochSecond();
        return (int) Math.max(1, delta);
    }

    public static String resetAtIso(long resetAtEpochSeconds) {
        return Instant.ofEpochSecond(resetAtEpochSeconds).toString();
    }

    private static long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(String.valueOf(value));
    }
}
