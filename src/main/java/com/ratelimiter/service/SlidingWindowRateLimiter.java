package com.ratelimiter.service;

import com.ratelimiter.model.RateLimitConfig;
import com.ratelimiter.model.RateLimitResult;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class SlidingWindowRateLimiter implements RateLimiter {

    static final String KEY_PREFIX = "rl:sw:";

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> SCRIPT;

    static {
        SCRIPT = new DefaultRedisScript<>();
        SCRIPT.setLocation(new ClassPathResource("scripts/sliding_window.lua"));
        SCRIPT.setResultType(List.class);
    }

    private final StringRedisTemplate redis;

    public SlidingWindowRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    @SuppressWarnings("unchecked")
    public RateLimitResult check(String key, RateLimitConfig config, int cost) {
        long windowMs = (long) config.windowSeconds() * 1000;

        List<Long> result = (List<Long>) redis.execute(
                SCRIPT,
                List.of(KEY_PREFIX + key),
                String.valueOf(config.limit()),
                String.valueOf(windowMs),
                String.valueOf(System.currentTimeMillis()),
                UUID.randomUUID().toString(),
                String.valueOf(cost)
        );

        if (result == null || result.size() < 3) {
            throw new IllegalStateException("Unexpected response from sliding_window.lua for key: " + key);
        }

        return new RateLimitResult(
                result.get(0) == 1L,
                result.get(1),
                result.get(2)
        );
    }
}
