package com.ratelimiter.model;

public record RateLimitResponse(
        String key,
        boolean allowed,
        long remaining,
        long resetAfterMs,
        Algorithm algorithm
) {}
