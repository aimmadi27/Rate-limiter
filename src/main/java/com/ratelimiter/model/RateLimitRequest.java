package com.ratelimiter.model;

import jakarta.validation.constraints.NotBlank;

public record RateLimitRequest(
        @NotBlank String key,
        int cost
) {
    public RateLimitRequest {
        if (cost <= 0) cost = 1;
    }

    public RateLimitRequest(String key) {
        this(key, 1);
    }
}
