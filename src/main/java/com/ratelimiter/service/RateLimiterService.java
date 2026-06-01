package com.ratelimiter.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ratelimiter.model.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class RateLimiterService {

    private static final String CONFIG_PREFIX  = "rl:config:";
    private static final String METRICS_PREFIX = "rl:metrics:";

    private final StringRedisTemplate redis;
    private final TokenBucketRateLimiter tokenBucket;
    private final SlidingWindowRateLimiter slidingWindow;
    private final ObjectMapper objectMapper;

    public RateLimiterService(
            StringRedisTemplate redis,
            TokenBucketRateLimiter tokenBucket,
            SlidingWindowRateLimiter slidingWindow,
            ObjectMapper objectMapper) {
        this.redis        = redis;
        this.tokenBucket  = tokenBucket;
        this.slidingWindow = slidingWindow;
        this.objectMapper = objectMapper;
    }

    public RateLimitResponse check(RateLimitRequest request) {
        RateLimitConfig config = loadConfig(request.key());

        RateLimiter limiter = config.algorithm() == Algorithm.TOKEN_BUCKET
                ? tokenBucket
                : slidingWindow;

        RateLimitResult result = limiter.check(request.key(), config, request.cost());

        recordMetrics(request.key(), result.allowed());

        return new RateLimitResponse(
                request.key(),
                result.allowed(),
                result.remaining(),
                result.resetAfterMs(),
                config.algorithm()
        );
    }

    public RateLimitConfig updateConfig(String key, RateLimitConfig config) {
        try {
            redis.opsForValue().set(CONFIG_PREFIX + key, objectMapper.writeValueAsString(config));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize config for key: " + key, e);
        }
        return config;
    }

    public RateLimitMetrics getMetrics(String key) {
        String metricsKey = METRICS_PREFIX + key;
        Map<Object, Object> raw = redis.opsForHash().entries(metricsKey);

        long total   = longOrZero(raw.get("total"));
        long allowed = longOrZero(raw.get("allowed"));
        long denied  = longOrZero(raw.get("denied"));
        long lastTs  = longOrZero(raw.get("lastTs"));
        double rate  = total == 0 ? 0.0 : (double) allowed / total;

        return new RateLimitMetrics(key, total, allowed, denied, rate, lastTs);
    }

    private RateLimitConfig loadConfig(String key) {
        String json = redis.opsForValue().get(CONFIG_PREFIX + key);
        if (json == null) {
            return RateLimitConfig.defaultTokenBucket();
        }
        try {
            return objectMapper.readValue(json, RateLimitConfig.class);
        } catch (JsonProcessingException e) {
            return RateLimitConfig.defaultTokenBucket();
        }
    }

    private void recordMetrics(String key, boolean allowed) {
        String metricsKey = METRICS_PREFIX + key;
        redis.opsForHash().increment(metricsKey, "total", 1);
        redis.opsForHash().increment(metricsKey, allowed ? "allowed" : "denied", 1);
        redis.opsForHash().put(metricsKey, "lastTs", String.valueOf(System.currentTimeMillis()));
    }

    private long longOrZero(Object value) {
        if (value == null) return 0L;
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
