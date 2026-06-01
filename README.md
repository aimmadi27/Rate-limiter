# Distributed Rate Limiter

A Spring Boot 3 / Java 21 service that provides distributed rate limiting via Redis, supporting two algorithms: **Token Bucket** and **Sliding Window**. All state is stored in Redis so the limiter is horizontally scalable — multiple service replicas share the same Redis backend.

---

## Architecture

```
HTTP Request
     │
     ▼
RateLimiterController
     │
     ▼
RateLimiterService ──── loads per-key RateLimitConfig (rl:config:{key})
     │                   updates per-key metrics    (rl:metrics:{key})
     ├── TOKEN_BUCKET ──► TokenBucketRateLimiter
     │                        └── Redis Hash  (rl:tb:{key})
     │                            fields: tokens, last_refill
     │                            Lua script: atomic refill + consume
     │
     └── SLIDING_WINDOW ► SlidingWindowRateLimiter
                              └── Redis Sorted Set (rl:sw:{key})
                                  score = request timestamp (ms)
                                  Lua script: trim + count + add
```

### Token Bucket

A virtual bucket holds up to `limit` tokens. Each request costs `cost` tokens. Tokens are refilled at `refillRate` tokens/second up to the bucket capacity. If the bucket doesn't have enough tokens, the request is denied and `resetAfterMs` tells the caller how long to wait.

All state (`tokens`, `last_refill`) is stored in a Redis Hash and mutated inside a single Lua script, making the read-modify-write atomic without distributed locks.

### Sliding Window

Every allowed request is recorded as a member of a Redis Sorted Set, with the current timestamp as its score. Before each check, entries older than `windowSeconds` ago are trimmed (`ZREMRANGEBYSCORE`). If the remaining count is below `limit`, the request is admitted. `resetAfterMs` is derived from the score of the oldest surviving entry.

The entire trim + count + add operation runs inside a single Lua script.

### Config & Metrics

Per-key configuration is serialized as JSON and stored with `SET rl:config:{key}`. If no config exists, Token Bucket with `limit=10, refillRate=1/s` is used as the default. Metrics (total / allowed / denied / lastTs) are maintained in a Redis Hash via `HINCRBY`.

---

## API Reference

### POST /api/ratelimit/check

Check whether a request is within the rate limit.

**Request body**
```json
{
  "key": "user:42",
  "cost": 1
}
```

| Field | Type    | Required | Description                        |
|-------|---------|----------|------------------------------------|
| key   | string  | yes      | Client identifier (user, IP, etc.) |
| cost  | integer | no       | Tokens to consume (default: 1)     |

**200 OK — allowed**
```json
{
  "key": "user:42",
  "allowed": true,
  "remaining": 9,
  "resetAfterMs": 0,
  "algorithm": "TOKEN_BUCKET"
}
```

**429 Too Many Requests — denied**
```json
{
  "key": "user:42",
  "allowed": false,
  "remaining": 0,
  "resetAfterMs": 850,
  "algorithm": "SLIDING_WINDOW"
}
```

---

### PUT /api/ratelimit/config/{key}

Create or update the rate limit configuration for a key.

**Request body**
```json
{
  "algorithm": "SLIDING_WINDOW",
  "limit": 100,
  "windowSeconds": 60,
  "refillRate": 1.0
}
```

| Field         | Type    | Algorithms       | Description                           |
|---------------|---------|------------------|---------------------------------------|
| algorithm     | enum    | both             | `TOKEN_BUCKET` or `SLIDING_WINDOW`    |
| limit         | integer | both             | Capacity (TB) or max requests (SW)    |
| windowSeconds | integer | SLIDING_WINDOW   | Width of the sliding window           |
| refillRate    | double  | TOKEN_BUCKET     | Tokens regenerated per second         |

**200 OK** — returns the saved config.

---

### GET /api/ratelimit/metrics/{key}

Retrieve lifetime counters for a key.

**200 OK**
```json
{
  "key": "user:42",
  "totalRequests": 150,
  "allowedRequests": 140,
  "deniedRequests": 10,
  "allowRate": 0.933,
  "lastRequestEpochMs": 1717000000000
}
```

---

## How to Run

### With Docker Compose (recommended)

```bash
docker compose up --build
```

The service starts on `http://localhost:8080`. Redis is exposed on `localhost:6379`.

### Locally (requires Redis on localhost:6379)

```bash
./mvnw spring-boot:run
```

### Quick smoke test

```bash
# Set a 5-request-per-minute sliding window for "demo-key"
curl -s -X PUT http://localhost:8080/api/ratelimit/config/demo-key \
  -H 'Content-Type: application/json' \
  -d '{"algorithm":"SLIDING_WINDOW","limit":5,"windowSeconds":60,"refillRate":1.0}' | jq .

# Fire 6 requests — the 6th should return HTTP 429
for i in {1..6}; do
  echo -n "Request $i: "
  curl -s -o /dev/null -w "%{http_code}" -X POST http://localhost:8080/api/ratelimit/check \
    -H 'Content-Type: application/json' \
    -d '{"key":"demo-key","cost":1}'
  echo
done

# View metrics
curl -s http://localhost:8080/api/ratelimit/metrics/demo-key | jq .
```

---

## Running Tests

Integration tests spin up a real Redis instance via Testcontainers (Docker must be running).

```bash
./mvnw test
```

Test coverage includes:
- Token Bucket: first request allowed, bucket depletion, refill after time, cost > capacity rejection, metrics accuracy
- Sliding Window: requests up to limit allowed, over-limit denied, window expiry, remaining count, config hot-swap

---

## Redis Key Layout

| Pattern              | Type        | Purpose                         |
|----------------------|-------------|---------------------------------|
| `rl:tb:{key}`        | Hash        | Token bucket state              |
| `rl:sw:{key}`        | Sorted Set  | Sliding window request log      |
| `rl:config:{key}`    | String/JSON | Per-key algorithm configuration |
| `rl:metrics:{key}`   | Hash        | Lifetime counters               |
