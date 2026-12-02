package com.orderflow.auth.service;

import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.auth.config.AuthSecurityProperties.RedisFailureMode;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.RevocationKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Redis-backed login rate limiter with explicit safe behavior when Redis is unavailable.
 */
@Service
public class LoginRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimiter.class);

    private final StringRedisTemplate redisTemplate;
    private final AuthSecurityProperties.RateLimitProperties properties;
    private final Map<String, LocalWindow> localFallbackWindows = new ConcurrentHashMap<>();

    public LoginRateLimiter(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            AuthSecurityProperties authProperties
    ) {
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.properties = authProperties.getRateLimit();
    }

    public void checkAllowed(String clientIp, String normalizedEmail) {
        if (!properties.isEnabled()) {
            return;
        }
        String key = RevocationKeys.loginRateLimitKey(safePart(clientIp), safePart(normalizedEmail));
        if (redisTemplate != null) {
            try {
                String currentRaw = redisTemplate.opsForValue().get(key);
                if (currentRaw != null && Long.parseLong(currentRaw) >= properties.getMaxAttempts()) {
                    throw new BusinessException(
                            ErrorCode.RATE_LIMIT_EXCEEDED,
                            "Too many failed login attempts. Please wait before trying again."
                    );
                }
                return;
            } catch (BusinessException ex) {
                throw ex;
            } catch (Exception ex) {
                handleRedisFailure("check", ex);
                checkLocalFallback(key);
                return;
            }
        }
        checkLocalFallback(key);
    }

    public void recordFailure(String clientIp, String normalizedEmail) {
        if (!properties.isEnabled()) {
            return;
        }
        String key = RevocationKeys.loginRateLimitKey(safePart(clientIp), safePart(normalizedEmail));
        if (redisTemplate != null) {
            try {
                Long count = redisTemplate.opsForValue().increment(key);
                if (count != null && count == 1L) {
                    redisTemplate.expire(key, Duration.ofSeconds(properties.getWindowSeconds()));
                }
                return;
            } catch (Exception ex) {
                handleRedisFailure("increment", ex);
                incrementLocalFallback(key);
                return;
            }
        }
        incrementLocalFallback(key);
    }

    public void clearFailures(String clientIp, String normalizedEmail) {
        String key = RevocationKeys.loginRateLimitKey(safePart(clientIp), safePart(normalizedEmail));
        localFallbackWindows.remove(key);
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(key);
            } catch (Exception ex) {
                log.warn("Unable to clear Redis login rate-limit counter: {}", ex.getMessage());
            }
        }
    }

    private void handleRedisFailure(String operation, Exception ex) {
        log.warn("Redis unavailable during login rate-limit {} [mode={}]: {}",
                operation, properties.getRedisFailureMode(), ex.getMessage());
        if (properties.getRedisFailureMode() == RedisFailureMode.FAIL_CLOSED) {
            throw new BusinessException(
                    ErrorCode.DOWNSTREAM_UNAVAILABLE,
                    "Authentication rate-limiting store is unavailable; failing closed"
            );
        }
    }

    private void checkLocalFallback(String key) {
        LocalWindow window = localFallbackWindows.get(key);
        if (window != null) {
            if (Instant.now().isAfter(window.expiresAt())) {
                localFallbackWindows.remove(key, window);
            } else if (window.attempts().get() >= properties.getMaxAttempts()) {
                throw new BusinessException(
                        ErrorCode.RATE_LIMIT_EXCEEDED,
                        "Too many failed login attempts. Please wait before trying again."
                );
            }
        }
    }

    private void incrementLocalFallback(String key) {
        Instant now = Instant.now();
        localFallbackWindows.compute(key, (k, existing) -> {
            if (existing == null || now.isAfter(existing.expiresAt())) {
                return new LocalWindow(new AtomicInteger(1), now.plusSeconds(properties.getWindowSeconds()));
            }
            existing.attempts().incrementAndGet();
            return existing;
        });
    }

    private String safePart(String value) {
        return (value == null || value.isBlank()) ? "unknown" : value.trim().toLowerCase();
    }

    private record LocalWindow(AtomicInteger attempts, Instant expiresAt) {
    }
}
