package com.orderflow.auth.service;

import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.common.contract.RevocationKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Publishes short-lived access-token, session-family, and user-level invalidation markers to Redis.
 */
@Service
public class RedisRevocationService {

    private static final Logger log = LoggerFactory.getLogger(RedisRevocationService.class);

    private final StringRedisTemplate redisTemplate;
    private final AuthSecurityProperties authProperties;

    public RedisRevocationService(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            AuthSecurityProperties authProperties
    ) {
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.authProperties = authProperties;
    }

    public void revokeAccessToken(String jti, Instant expiresAt) {
        if (redisTemplate == null || jti == null || jti.isBlank()) {
            return;
        }
        long remainingSeconds = expiresAt != null
                ? Math.max(5L, expiresAt.getEpochSecond() - Instant.now().getEpochSecond())
                : authProperties.getAccessTokenTtlSeconds();
        writeKey(RevocationKeys.jtiKey(jti), "revoked", Duration.ofSeconds(remainingSeconds));
    }

    public void revokeSessionFamily(UUID familyId) {
        if (redisTemplate == null || familyId == null) {
            return;
        }
        Duration ttl = Duration.ofSeconds(Math.max(60L, authProperties.getAccessTokenTtlSeconds() + 60L));
        writeKey(RevocationKeys.sessionKey(familyId.toString()), "revoked", ttl);
    }

    public void revokeUserTokensBefore(UUID userId, Instant cutoff) {
        if (redisTemplate == null || userId == null || cutoff == null) {
            return;
        }
        Duration ttl = Duration.ofSeconds(Math.max(60L, authProperties.getAccessTokenTtlSeconds() + 60L));
        writeKey(RevocationKeys.userMinIatKey(userId.toString()), String.valueOf(cutoff.toEpochMilli()), ttl);
    }

    private void writeKey(String key, String value, Duration ttl) {
        try {
            redisTemplate.opsForValue().set(key, value, ttl);
        } catch (Exception ex) {
            log.warn("Unable to write revocation marker to Redis [key={}]: {}", key, ex.getMessage());
        }
    }
}
