package com.orderflow.common.resilience;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Optional Redis fast-path lease lock for scheduled background sweeps across multiple instances.
 * When Redis is unavailable, gracefully falls back to PostgreSQL row-level locking
 * (SELECT ... FOR UPDATE SKIP LOCKED and atomic conditional updates).
 */
public class DistributedJobLock {

    private static final Logger log = LoggerFactory.getLogger(DistributedJobLock.class);
    private static final String PREFIX = "orderflow:lock:";
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    public DistributedJobLock(ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.redisTemplateProvider = redisTemplateProvider;
    }

    public boolean executeWithOptionalLock(String lockName, Duration ttl, Runnable task) {
        StringRedisTemplate redis = redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
        if (redis == null) {
            task.run();
            return true;
        }

        String key = PREFIX + lockName;
        String token = UUID.randomUUID().toString();
        boolean acquired;
        try {
            acquired = Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, ttl));
        } catch (Exception ex) {
            log.warn("Redis lock '{}' unavailable ({}); falling back to PostgreSQL row-level locking",
                    key, ex.getMessage());
            task.run();
            return true;
        }

        if (!acquired) {
            log.debug("Skipping scheduled job '{}': Redis lock already held by peer instance", key);
            return false;
        }

        try {
            task.run();
            return true;
        } finally {
            try {
                redis.execute(RELEASE_SCRIPT, List.of(key), token);
            } catch (Exception ex) {
                log.debug("Non-fatal error releasing Redis lock '{}': {}", key, ex.getMessage());
            }
        }
    }
}
