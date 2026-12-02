package com.orderflow.common.web.security;

import com.orderflow.common.contract.RevocationKeys;
import com.orderflow.common.contract.SecurityConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;

/**
 * Checks per-token JTI, session family, and user-wide revocation cutoffs in Redis.
 */
public class RedisTokenRevocationChecker implements TokenRevocationChecker {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenRevocationChecker.class);

    private final StringRedisTemplate redisTemplate;
    private final OrderFlowJwtProperties.RevocationProperties properties;

    public RedisTokenRevocationChecker(
            StringRedisTemplate redisTemplate,
            OrderFlowJwtProperties.RevocationProperties properties
    ) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    @Override
    public OAuth2Error validate(Jwt jwt) {
        if (!properties.isEnabled()) {
            return null;
        }
        String jti = jwt.getId();
        String sid = jwt.getClaimAsString(SecurityConstants.CLAIM_SESSION_ID);
        String sub = jwt.getSubject();

        if (jti == null || jti.isBlank() || sid == null || sid.isBlank() || sub == null || sub.isBlank()) {
            return REVOKED_TOKEN_ERROR;
        }

        List<String> keys = List.of(
                RevocationKeys.jtiKey(jti),
                RevocationKeys.sessionKey(sid),
                RevocationKeys.userMinIatKey(sub)
        );

        try {
            List<String> values = redisTemplate.opsForValue().multiGet(keys);
            if (values == null || values.size() < 3) {
                return null;
            }
            if (values.get(0) != null || values.get(1) != null) {
                return REVOKED_TOKEN_ERROR;
            }
            String minIatRaw = values.get(2);
            if (minIatRaw != null && !minIatRaw.isBlank()) {
                long minIatMs = Long.parseLong(minIatRaw.trim());
                Instant issuedAt = jwt.getIssuedAt();
                if (issuedAt == null || issuedAt.toEpochMilli() < minIatMs) {
                    return REVOKED_TOKEN_ERROR;
                }
            }
            return null;
        } catch (Exception ex) {
            log.warn("Redis token revocation check failed [failClosed={}]: {}", properties.isFailClosed(), ex.getMessage());
            if (properties.isFailClosed()) {
                return REVOCATION_UNAVAILABLE_ERROR;
            }
            return null;
        }
    }
}
