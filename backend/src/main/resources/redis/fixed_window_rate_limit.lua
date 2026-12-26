-- Atomic fixed-window limiter.
-- KEYS[1] = ml:rl:<tenantId>:<feature>
-- ARGV[1] = limit
-- ARGV[2] = window seconds
-- Returns {allowed, remaining, resetAtEpochSeconds}

local key = KEYS[1]
local limit = tonumber(ARGV[1])
local windowSeconds = tonumber(ARGV[2])

local redisTime = redis.call('TIME')
local nowSeconds = tonumber(redisTime[1])
local window = math.floor(nowSeconds / windowSeconds)
local resetAt = (window + 1) * windowSeconds
local ttlSeconds = windowSeconds * 2

local storedWindow = redis.call('HGET', key, 'window')
local count = 0
if storedWindow ~= false and tonumber(storedWindow) == window then
    count = tonumber(redis.call('HGET', key, 'count') or '0')
end

if count >= limit then
    return {0, 0, resetAt}
end

count = count + 1
redis.call('HSET', key, 'window', window, 'count', count)
redis.call('EXPIRE', key, ttlSeconds)

return {1, limit - count, resetAt}
