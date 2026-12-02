package com.orderflow.gateway.service;

import com.orderflow.common.contract.RevocationKeys;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.gateway.config.GatewayJwtProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;

/**
 * Non-blocking reactive Redis token revocation check for API Gateway requests.
 */
@Service
public class ReactiveTokenRevocationService {

    private static final Logger log = LoggerFactory.getLogger(ReactiveTokenRevocationService.class);
    private static final OAuth2Error REVOKED_ERROR =
            new OAuth2Error("invalid_token", "Token or session has been revoked", null);
    private static final OAuth2Error REVOCATION_UNAVAILABLE_ERROR =
            new OAuth2Error("revocation_unavailable", "Token revocation store is unavailable", null);

    private final ReactiveStringRedisTemplate redisTemplate;
    private final GatewayJwtProperties.Revocation properties;

    public ReactiveTokenRevocationService(
            ObjectProvider<ReactiveStringRedisTemplate> redisTemplateProvider,
            GatewayJwtProperties jwtProperties
    ) {
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.properties = jwtProperties.getRevocation();
    }

    public Mono<Jwt> assertNotRevoked(Jwt jwt) {
        if (!properties.isEnabled()) {
            return Mono.just(jwt);
        }
        if (redisTemplate == null) {
            return properties.isFailClosed()
                    ? Mono.error(new OAuth2AuthenticationException(REVOCATION_UNAVAILABLE_ERROR))
                    : Mono.just(jwt);
        }

        String jti = jwt.getId();
        String sid = jwt.getClaimAsString(SecurityConstants.CLAIM_SESSION_ID);
        String sub = jwt.getSubject();

        if (jti == null || jti.isBlank() || sid == null || sid.isBlank() || sub == null || sub.isBlank()) {
            return Mono.error(new JwtValidationException("Missing required token tracking claims", List.of(REVOKED_ERROR)));
        }

        List<String> keys = List.of(
                RevocationKeys.jtiKey(jti),
                RevocationKeys.sessionKey(sid),
                RevocationKeys.userMinIatKey(sub)
        );

        return redisTemplate.opsForValue().multiGet(keys)
                .flatMap(values -> {
                    if (values != null && values.size() >= 3) {
                        if (values.get(0) != null || values.get(1) != null) {
                            return Mono.<Jwt>error(new JwtValidationException("Token revoked", List.of(REVOKED_ERROR)));
                        }
                        String minIatRaw = values.get(2);
                        if (minIatRaw != null && !minIatRaw.isBlank()) {
                            long minIatMs = Long.parseLong(minIatRaw.trim());
                            Instant issuedAt = jwt.getIssuedAt();
                            if (issuedAt == null || issuedAt.toEpochMilli() < minIatMs) {
                                return Mono.<Jwt>error(new JwtValidationException("Session invalidated", List.of(REVOKED_ERROR)));
                            }
                        }
                    }
                    return Mono.just(jwt);
                })
                .onErrorResume(ex -> {
                    if (ex instanceof JwtValidationException) {
                        return Mono.error(ex);
                    }
                    log.warn("Reactive Redis revocation check failed [failClosed={}]: {}",
                            properties.isFailClosed(), ex.getMessage());
                    if (properties.isFailClosed()) {
                        return Mono.error(new OAuth2AuthenticationException(REVOCATION_UNAVAILABLE_ERROR));
                    }
                    return Mono.just(jwt);
                });
    }
}
