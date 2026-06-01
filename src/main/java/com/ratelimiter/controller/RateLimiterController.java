package com.ratelimiter.controller;

import com.ratelimiter.model.*;
import com.ratelimiter.service.RateLimiterService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ratelimit")
public class RateLimiterController {

    private final RateLimiterService service;

    public RateLimiterController(RateLimiterService service) {
        this.service = service;
    }

    @PostMapping("/check")
    public ResponseEntity<RateLimitResponse> check(@Valid @RequestBody RateLimitRequest request) {
        RateLimitResponse response = service.check(request);
        HttpStatus status = response.allowed() ? HttpStatus.OK : HttpStatus.TOO_MANY_REQUESTS;
        return ResponseEntity.status(status).body(response);
    }

    @PutMapping("/config/{key}")
    public ResponseEntity<RateLimitConfig> updateConfig(
            @PathVariable String key,
            @Valid @RequestBody RateLimitConfig config) {
        return ResponseEntity.ok(service.updateConfig(key, config));
    }

    @GetMapping("/metrics/{key}")
    public ResponseEntity<RateLimitMetrics> getMetrics(@PathVariable String key) {
        return ResponseEntity.ok(service.getMetrics(key));
    }
}
