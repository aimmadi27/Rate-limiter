package com.ratelimiter.integration;

import com.ratelimiter.model.*;
import com.ratelimiter.service.RateLimiterService;
import com.ratelimiter.service.TokenBucketRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
class TokenBucketIntegrationTest {

    @Container
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", redis::getFirstMappedPort);
    }

    @Autowired
    private RateLimiterService service;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private static final String KEY = "test:tb:user1";

    @BeforeEach
    void flushKey() {
        redisTemplate.delete(TokenBucketRateLimiter.KEY_PREFIX + KEY);
        redisTemplate.delete("rl:config:" + KEY);
        redisTemplate.delete("rl:metrics:" + KEY);
    }

    @Test
    void firstRequest_isAllowed() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.TOKEN_BUCKET, 5, 60, 1.0));

        RateLimitResponse response = service.check(new RateLimitRequest(KEY, 1));

        assertThat(response.allowed()).isTrue();
        assertThat(response.remaining()).isEqualTo(4);
        assertThat(response.algorithm()).isEqualTo(Algorithm.TOKEN_BUCKET);
    }

    @Test
    void consecutiveRequests_depleteBucket() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.TOKEN_BUCKET, 3, 60, 0.1));

        RateLimitResponse r1 = service.check(new RateLimitRequest(KEY, 1));
        RateLimitResponse r2 = service.check(new RateLimitRequest(KEY, 1));
        RateLimitResponse r3 = service.check(new RateLimitRequest(KEY, 1));
        RateLimitResponse r4 = service.check(new RateLimitRequest(KEY, 1));

        assertThat(r1.allowed()).isTrue();
        assertThat(r2.allowed()).isTrue();
        assertThat(r3.allowed()).isTrue();
        assertThat(r4.allowed()).isFalse();
    }

    @Test
    void deniedResponse_includesResetAfterMs() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.TOKEN_BUCKET, 1, 60, 1.0));

        service.check(new RateLimitRequest(KEY, 1)); // deplete
        RateLimitResponse denied = service.check(new RateLimitRequest(KEY, 1));

        assertThat(denied.allowed()).isFalse();
        assertThat(denied.resetAfterMs()).isGreaterThan(0);
    }

    @Test
    void costGreaterThanCapacity_alwaysDenied() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.TOKEN_BUCKET, 3, 60, 1.0));

        RateLimitResponse response = service.check(new RateLimitRequest(KEY, 10));

        assertThat(response.allowed()).isFalse();
    }

    @Test
    void tokensRefillOverTime() throws InterruptedException {
        // capacity=2, refill=2/s — bucket depletes after 2 requests, refills 2 tokens in ~1s
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.TOKEN_BUCKET, 2, 60, 2.0));

        service.check(new RateLimitRequest(KEY, 1));
        service.check(new RateLimitRequest(KEY, 1));
        RateLimitResponse denied = service.check(new RateLimitRequest(KEY, 1));
        assertThat(denied.allowed()).isFalse();

        Thread.sleep(1100);

        RateLimitResponse refilled = service.check(new RateLimitRequest(KEY, 1));
        assertThat(refilled.allowed()).isTrue();
    }

    @Test
    void metrics_trackAllowedAndDenied() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.TOKEN_BUCKET, 2, 60, 0.1));

        service.check(new RateLimitRequest(KEY, 1));
        service.check(new RateLimitRequest(KEY, 1));
        service.check(new RateLimitRequest(KEY, 1)); // denied

        RateLimitMetrics metrics = service.getMetrics(KEY);

        assertThat(metrics.totalRequests()).isEqualTo(3);
        assertThat(metrics.allowedRequests()).isEqualTo(2);
        assertThat(metrics.deniedRequests()).isEqualTo(1);
        assertThat(metrics.allowRate()).isEqualTo(2.0 / 3.0);
        assertThat(metrics.lastRequestEpochMs()).isGreaterThan(0);
    }

    @Test
    void remaining_decreasesWithEachAllowedRequest() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.TOKEN_BUCKET, 5, 60, 0.1));

        long prev = 5;
        for (int i = 0; i < 5; i++) {
            RateLimitResponse r = service.check(new RateLimitRequest(KEY, 1));
            assertThat(r.allowed()).isTrue();
            assertThat(r.remaining()).isLessThan(prev);
            prev = r.remaining();
        }
    }
}
