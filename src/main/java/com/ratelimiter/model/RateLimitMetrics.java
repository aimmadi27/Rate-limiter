package com.ratelimiter.model;

public record RateLimitMetrics(
        String key,
        long totalRequests,
        long allowedRequests,
        long deniedRequests,
        double allowRate,
        long lastRequestEpochMs
) {}
