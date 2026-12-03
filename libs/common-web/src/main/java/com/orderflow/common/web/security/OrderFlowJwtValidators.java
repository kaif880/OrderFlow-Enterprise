package com.orderflow.common.web.security;

import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.contract.SecurityRole;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Shared strict JWT claim validators and RBAC authority converter for OrderFlow services.
 */
public final class OrderFlowJwtValidators {

    private static final Pattern VALID_SCOPE_PATTERN = Pattern.compile("^[A-Z0-9_]{3,64}$");

    private OrderFlowJwtValidators() {
    }

    public static OAuth2TokenValidator<Jwt> buildValidator(
            OrderFlowJwtProperties properties,
            TokenRevocationChecker revocationChecker
    ) {
        OAuth2TokenValidator<Jwt> timestamp = new JwtTimestampValidator(Duration.ofSeconds(properties.getClockSkewSeconds()));
        OAuth2TokenValidator<Jwt> issuer = new JwtIssuerValidator(properties.getIssuer());

        OAuth2TokenValidator<Jwt> audienceAndClaims = jwt -> {
            List<String> aud = jwt.getAudience();
            if (aud == null || !aud.contains(properties.getAudience())) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Token missing required audience", null));
            }
            if (jwt.getSubject() == null || jwt.getSubject().isBlank()
                    || jwt.getId() == null || jwt.getId().isBlank()
                    || jwt.getClaimAsString(SecurityConstants.CLAIM_SESSION_ID) == null) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Token missing mandatory security claims", null));
            }
            List<String> roles = jwt.getClaimAsStringList(SecurityConstants.CLAIM_ROLES);
            List<String> scopes = jwt.getClaimAsStringList(SecurityConstants.CLAIM_SCOPES);
            boolean hasRoles = roles != null && !roles.isEmpty();
            boolean hasScopes = scopes != null && !scopes.isEmpty();
            if (!hasRoles && !hasScopes) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Token contains no granted roles or scopes", null));
            }
            return OAuth2TokenValidatorResult.success();
        };

        OAuth2TokenValidator<Jwt> revocation = jwt -> {
            if (revocationChecker == null) {
                return OAuth2TokenValidatorResult.success();
            }
            OAuth2Error err = revocationChecker.validate(jwt);
            return err == null ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(err);
        };

        return new DelegatingOAuth2TokenValidator<>(timestamp, issuer, audienceAndClaims, revocation);
    }

    public static JwtAuthenticationConverter buildJwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(OrderFlowJwtValidators::extractAuthorities);
        return converter;
    }

    public static Collection<GrantedAuthority> extractAuthorities(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        List<String> roles = jwt.getClaimAsStringList(SecurityConstants.CLAIM_ROLES);
        if (roles != null) {
            roles.stream()
                    .map(r -> SecurityRole.fromString(r).map(SecurityRole::authority).orElse(null))
                    .filter(Objects::nonNull)
                    .map(SimpleGrantedAuthority::new)
                    .forEach(authorities::add);
        }
        List<String> scopes = jwt.getClaimAsStringList(SecurityConstants.CLAIM_SCOPES);
        if (scopes != null) {
            scopes.stream()
                    .filter(Objects::nonNull)
                    .map(s -> s.trim().toUpperCase(Locale.ROOT))
                    .filter(s -> VALID_SCOPE_PATTERN.matcher(s).matches())
                    .map(s -> new SimpleGrantedAuthority("SCOPE_" + s))
                    .forEach(authorities::add);
        }
        return List.copyOf(authorities);
    }
}
