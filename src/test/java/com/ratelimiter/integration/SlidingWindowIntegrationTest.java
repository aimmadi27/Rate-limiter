package com.ratelimiter.integration;

import com.ratelimiter.model.*;
import com.ratelimiter.service.RateLimiterService;
import com.ratelimiter.service.SlidingWindowRateLimiter;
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
class SlidingWindowIntegrationTest {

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

    private static final String KEY = "test:sw:user1";

    @BeforeEach
    void flushKey() {
        redisTemplate.delete(SlidingWindowRateLimiter.KEY_PREFIX + KEY);
        redisTemplate.delete("rl:config:" + KEY);
        redisTemplate.delete("rl:metrics:" + KEY);
    }

    @Test
    void firstRequest_isAllowed() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 5, 60, 1.0));

        RateLimitResponse response = service.check(new RateLimitRequest(KEY, 1));

        assertThat(response.allowed()).isTrue();
        assertThat(response.remaining()).isEqualTo(4);
        assertThat(response.algorithm()).isEqualTo(Algorithm.SLIDING_WINDOW);
    }

    @Test
    void requestsUpToLimit_areAllAllowed() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 3, 60, 1.0));

        for (int i = 0; i < 3; i++) {
            RateLimitResponse r = service.check(new RateLimitRequest(KEY, 1));
            assertThat(r.allowed()).as("request %d should be allowed", i + 1).isTrue();
        }
    }

    @Test
    void requestBeyondLimit_isDenied() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 3, 60, 1.0));

        for (int i = 0; i < 3; i++) {
            service.check(new RateLimitRequest(KEY, 1));
        }
        RateLimitResponse over = service.check(new RateLimitRequest(KEY, 1));

        assertThat(over.allowed()).isFalse();
        assertThat(over.remaining()).isEqualTo(0);
    }

    @Test
    void deniedResponse_includesResetAfterMs() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 1, 60, 1.0));

        service.check(new RateLimitRequest(KEY, 1));
        RateLimitResponse denied = service.check(new RateLimitRequest(KEY, 1));

        assertThat(denied.allowed()).isFalse();
        assertThat(denied.resetAfterMs()).isGreaterThan(0);
    }

    @Test
    void windowExpiry_allowsNewRequests() throws InterruptedException {
        // 1-second window — entries should slide out after ~1s
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 2, 1, 1.0));

        service.check(new RateLimitRequest(KEY, 1));
        service.check(new RateLimitRequest(KEY, 1));
        RateLimitResponse denied = service.check(new RateLimitRequest(KEY, 1));
        assertThat(denied.allowed()).isFalse();

        Thread.sleep(1100);

        RateLimitResponse allowed = service.check(new RateLimitRequest(KEY, 1));
        assertThat(allowed.allowed()).isTrue();
    }

    @Test
    void remaining_isZeroWhenLimitReached() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 3, 60, 1.0));

        RateLimitResponse r1 = service.check(new RateLimitRequest(KEY, 1));
        RateLimitResponse r2 = service.check(new RateLimitRequest(KEY, 1));
        RateLimitResponse r3 = service.check(new RateLimitRequest(KEY, 1));

        assertThat(r1.remaining()).isEqualTo(2);
        assertThat(r2.remaining()).isEqualTo(1);
        assertThat(r3.remaining()).isEqualTo(0);
    }

    @Test
    void metrics_trackAllowedAndDenied() {
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 2, 60, 1.0));

        service.check(new RateLimitRequest(KEY, 1));
        service.check(new RateLimitRequest(KEY, 1));
        service.check(new RateLimitRequest(KEY, 1)); // denied

        RateLimitMetrics metrics = service.getMetrics(KEY);

        assertThat(metrics.totalRequests()).isEqualTo(3);
        assertThat(metrics.allowedRequests()).isEqualTo(2);
        assertThat(metrics.deniedRequests()).isEqualTo(1);
        assertThat(metrics.lastRequestEpochMs()).isGreaterThan(0);
    }

    @Test
    void configUpdate_changesAlgorithmBehavior() {
        // Start with a limit=1 config
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 1, 60, 1.0));
        service.check(new RateLimitRequest(KEY, 1));
        assertThat(service.check(new RateLimitRequest(KEY, 1)).allowed()).isFalse();

        // Reconfigure to limit=5
        service.updateConfig(KEY, new RateLimitConfig(Algorithm.SLIDING_WINDOW, 5, 60, 1.0));
        assertThat(service.check(new RateLimitRequest(KEY, 1)).allowed()).isTrue();
    }
}
