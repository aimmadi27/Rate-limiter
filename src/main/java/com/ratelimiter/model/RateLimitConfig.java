package com.ratelimiter.model;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record RateLimitConfig(
        @NotNull Algorithm algorithm,

        @Positive int limit,

        // Sliding Window: width of the window
        @Positive int windowSeconds,

        // Token Bucket: token regeneration speed
        @Positive double refillRate
) {

    public static RateLimitConfig defaultTokenBucket() {
        return new RateLimitConfig(Algorithm.TOKEN_BUCKET, 10, 60, 1.0);
    }

    public static RateLimitConfig defaultSlidingWindow() {
        return new RateLimitConfig(Algorithm.SLIDING_WINDOW, 10, 60, 1.0);
    }
}
