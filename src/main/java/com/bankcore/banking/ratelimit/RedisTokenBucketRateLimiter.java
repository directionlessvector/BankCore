package com.bankcore.banking.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

/**
 * Atomic token-bucket rate limiter backed by Redis (Lua).
 * Survives multi-instance deployments; share one budget per caller key.
 *
 * <p>Each key stores {@code tokens} and last refill timestamp {@code ts} (ms epoch).
 * On tryAcquire, remaining tokens are refilled greedily, then one token is taken.
 */
@Component
public class RedisTokenBucketRateLimiter implements TransferRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenBucketRateLimiter.class);

    /**
     * Returns 1 if allowed, 0 if limited.
     * KEYS[1] = bucket key
     * ARGV[1] = capacity
     * ARGV[2] = refill period ms
     * ARGV[3] = now ms
     */
    private static final String LUA = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local refill_ms = tonumber(ARGV[2])
            local now = tonumber(ARGV[3])
            local data = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(data[1])
            local ts = tonumber(data[2])
            if tokens == nil then
              tokens = capacity
              ts = now
            end
            local elapsed = math.max(0, now - ts)
            local refill = 0
            if refill_ms > 0 then
              refill = (elapsed / refill_ms) * capacity
            end
            tokens = math.min(capacity, tokens + refill)
            local allowed = 0
            if tokens >= 1 then
              tokens = tokens - 1
              allowed = 1
            end
            redis.call('HMSET', key, 'tokens', tokens, 'ts', now)
            redis.call('PEXPIRE', key, math.floor(refill_ms * 2))
            return allowed
            """;

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;
    private final DefaultRedisScript<Long> script;

    public RedisTokenBucketRateLimiter(StringRedisTemplate redis, RateLimitProperties properties) {
        this.redis = redis;
        this.properties = properties;
        this.script = new DefaultRedisScript<>();
        this.script.setScriptText(LUA);
        this.script.setResultType(Long.class);
    }

    @Override
    public boolean tryAcquire(String clientKey) {
        RateLimitProperties.Bucket cfg = properties.getTransfer();
        long refillMs = Duration.ofMinutes(Math.max(1, cfg.getRefillMinutes())).toMillis();
        String redisKey = properties.getKeyPrefix() + ":" + clientKey;
        try {
            Long allowed = redis.execute(
                    script,
                    Collections.singletonList(redisKey),
                    String.valueOf(cfg.getCapacity()),
                    String.valueOf(refillMs),
                    String.valueOf(System.currentTimeMillis()));
            return allowed != null && allowed == 1L;
        } catch (Exception ex) {
            log.error("Redis rate-limit backend failure for key={}", clientKey, ex);
            if (properties.getFailMode() == RateLimitProperties.FailMode.OPEN) {
                return true;
            }
            throw new RateLimitBackendException("Rate limit backend unavailable", ex);
        }
    }
}
