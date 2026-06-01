-- Token Bucket rate limiting algorithm
-- KEYS[1] = bucket key (rl:tb:{clientKey})
-- ARGV[1] = capacity  (max tokens)
-- ARGV[2] = refill_rate (tokens per second)
-- ARGV[3] = cost (tokens to consume, usually 1)
-- ARGV[4] = now (current time in milliseconds)
--
-- Returns: {allowed (0|1), remaining_tokens, reset_after_ms}

local key         = KEYS[1]
local capacity    = tonumber(ARGV[1])
local refill_rate = tonumber(ARGV[2])
local cost        = tonumber(ARGV[3])
local now         = tonumber(ARGV[4])

local data       = redis.call('HMGET', key, 'tokens', 'last_refill')
local tokens     = tonumber(data[1])
local last_refill = tonumber(data[2])

-- Bootstrap on first request
if tokens == nil then
    tokens      = capacity
    last_refill = now
end

-- Refill proportional to elapsed time
local elapsed_ms = now - last_refill
local refilled   = (elapsed_ms / 1000.0) * refill_rate
local new_tokens = math.min(capacity, tokens + refilled)

local allowed      = 0
local remaining    = math.floor(new_tokens)
local reset_after  = 0

if new_tokens >= cost then
    new_tokens = new_tokens - cost
    remaining  = math.floor(new_tokens)
    allowed    = 1
else
    -- Milliseconds until enough tokens accumulate
    local deficit = cost - new_tokens
    reset_after   = math.ceil((deficit / refill_rate) * 1000)
end

redis.call('HMSET', key,
    'tokens',      tostring(new_tokens),
    'last_refill', tostring(now))
redis.call('EXPIRE', key, 86400)

return {allowed, remaining, reset_after}
