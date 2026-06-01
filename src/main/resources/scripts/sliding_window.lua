-- Sliding Window rate limiting algorithm
-- KEYS[1] = sorted set key (rl:sw:{clientKey})
-- ARGV[1] = limit       (max requests per window)
-- ARGV[2] = window_ms   (window size in milliseconds)
-- ARGV[3] = now         (current time in milliseconds)
-- ARGV[4] = request_id  (unique ID for this request, used as zset member)
-- ARGV[5] = cost        (units to consume, usually 1)
--
-- Returns: {allowed (0|1), remaining, reset_after_ms}

local key        = KEYS[1]
local limit      = tonumber(ARGV[1])
local window_ms  = tonumber(ARGV[2])
local now        = tonumber(ARGV[3])
local request_id = ARGV[4]
local cost       = tonumber(ARGV[5]) or 1

-- Trim entries that have fallen outside the window
redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window_ms)

local count   = redis.call('ZCARD', key)
local allowed = 0
local reset_after = 0

if count + cost <= limit then
    for i = 1, cost do
        redis.call('ZADD', key, now, request_id .. ':' .. i)
    end
    count   = count + cost
    allowed = 1
else
    -- Time until the oldest entry slides out of the window
    local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
    if oldest and #oldest >= 2 then
        local oldest_time = tonumber(oldest[2])
        reset_after = math.max(0, oldest_time + window_ms - now)
    end
end

-- TTL slightly longer than the window so Redis cleans up stale keys
redis.call('PEXPIRE', key, window_ms + 5000)

local remaining = math.max(0, limit - count)
return {allowed, remaining, reset_after}
