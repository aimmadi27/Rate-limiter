package com.ratelimiter.service;

import com.ratelimiter.model.RateLimitConfig;
import com.ratelimiter.model.RateLimitResult;

public interface RateLimiter {
    RateLimitResult check(String key, RateLimitConfig config, int cost);
}
