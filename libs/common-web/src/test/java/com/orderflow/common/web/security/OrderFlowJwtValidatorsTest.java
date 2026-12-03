package com.orderflow.common.web.security;

import com.orderflow.common.contract.RevocationKeys;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.web.JsonSecurityErrorHandler;
import com.orderflow.common.web.OrderFlowSecurityAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderFlowJwtValidatorsTest {

    @Test
    void validatorAcceptsValidClaimsAndRejectsBadIssuerAudienceAndExpired() {
        OrderFlowJwtProperties props = new OrderFlowJwtProperties();
        props.setIssuer("https://auth.orderflow.local");
        props.setAudience("orderflow-api");
        props.setClockSkewSeconds(5);

        OAuth2TokenValidator<Jwt> validator = OrderFlowJwtValidators.buildValidator(props, jwt -> null);

        Jwt valid = jwt("https://auth.orderflow.local", List.of("orderflow-api"), Instant.now().plusSeconds(300), List.of("VIEWER"));
        assertThat(validator.validate(valid).hasErrors()).isFalse();

        Jwt wrongIssuer = jwt("https://other.local", List.of("orderflow-api"), Instant.now().plusSeconds(300), List.of("VIEWER"));
        assertThat(validator.validate(wrongIssuer).hasErrors()).isTrue();

        Jwt wrongAud = jwt("https://auth.orderflow.local", List.of("other-aud"), Instant.now().plusSeconds(300), List.of("VIEWER"));
        assertThat(validator.validate(wrongAud).hasErrors()).isTrue();

        Jwt expired = jwt("https://auth.orderflow.local", List.of("orderflow-api"), Instant.now().minusSeconds(60), List.of("VIEWER"));
        assertThat(validator.validate(expired).hasErrors()).isTrue();

        Jwt noRoles = jwt("https://auth.orderflow.local", List.of("orderflow-api"), Instant.now().plusSeconds(300), List.of());
        assertThat(validator.validate(noRoles).hasErrors()).isTrue();

        Jwt serviceJwt = Jwt.withTokenValue("svc-token")
                .header("alg", "RS256")
                .jti("jti-svc-1")
                .issuer("https://auth.orderflow.local")
                .audience(List.of("orderflow-api"))
                .subject("service:order-service")
                .issuedAt(Instant.now().minusSeconds(10))
                .expiresAt(Instant.now().plusSeconds(300))
                .claim(SecurityConstants.CLAIM_SCOPES, List.of(SecurityConstants.SCOPE_INVENTORY_ORCHESTRATION))
                .claim(SecurityConstants.CLAIM_SESSION_ID, "svc-sid-1")
                .claim(SecurityConstants.CLAIM_TOKEN_TYPE, SecurityConstants.TOKEN_TYPE_SERVICE)
                .build();
        assertThat(validator.validate(serviceJwt).hasErrors()).isFalse();
        assertThat(OrderFlowJwtValidators.extractAuthorities(serviceJwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("SCOPE_INVENTORY_ORCHESTRATION");
    }

    @Test
    void redisRevocationCheckerRejectsRevokedTokensAndHandlesRedisOutageExplicitly() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        OrderFlowJwtProperties.RevocationProperties revProps = new OrderFlowJwtProperties.RevocationProperties();
        revProps.setEnabled(true);
        revProps.setFailClosed(true);

        RedisTokenRevocationChecker checker = new RedisTokenRevocationChecker(redis, revProps);
        Jwt sample = jwt("https://auth.orderflow.local", List.of("orderflow-api"), Instant.now().plusSeconds(300), List.of("ADMIN"));
        List<String> expectedKeys = List.of(
                RevocationKeys.jtiKey("jti-1"),
                RevocationKeys.sessionKey("sid-1"),
                RevocationKeys.userMinIatKey("user-1")
        );

        when(ops.multiGet(expectedKeys)).thenReturn(Arrays.asList(null, null, null));
        assertThat(checker.validate(sample)).isNull();

        when(ops.multiGet(expectedKeys)).thenReturn(Arrays.asList("revoked", null, null));
        assertThat(checker.validate(sample)).isEqualTo(TokenRevocationChecker.REVOKED_TOKEN_ERROR);

        when(ops.multiGet(expectedKeys)).thenReturn(Arrays.asList(null, "revoked", null));
        assertThat(checker.validate(sample)).isEqualTo(TokenRevocationChecker.REVOKED_TOKEN_ERROR);

        long futureCutoffMs = Instant.now().plusSeconds(10).toEpochMilli();
        when(ops.multiGet(expectedKeys)).thenReturn(Arrays.asList(null, null, String.valueOf(futureCutoffMs)));
        assertThat(checker.validate(sample)).isEqualTo(TokenRevocationChecker.REVOKED_TOKEN_ERROR);

        when(ops.multiGet(anyList())).thenThrow(new RuntimeException("Redis down"));
        OAuth2Error failClosedErr = checker.validate(sample);
        assertThat(failClosedErr).isEqualTo(TokenRevocationChecker.REVOCATION_UNAVAILABLE_ERROR);

        revProps.setFailClosed(false);
        assertThat(checker.validate(sample)).isNull();
    }

    @Test
    void authorityConverterAndUntrustedIdentityHeaderFilterWorkAsExpected() throws Exception {
        Jwt jwt = jwt("https://auth.orderflow.local", List.of("orderflow-api"), Instant.now().plusSeconds(300), List.of("ADMIN", "UNKNOWN"));
        List<String> authorities = OrderFlowJwtValidators.extractAuthorities(jwt).stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
        assertThat(authorities).containsExactly("ROLE_ADMIN");

        UntrustedIdentityHeaderFilter filter = new UntrustedIdentityHeaderFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/system/security-context");
        request.addHeader("X-User-Roles", "ADMIN");
        request.addHeader("X-User-Id", "spoof");
        request.addHeader("X-Correlation-Id", "corr-123");

        AtomicReference<HttpServletRequest> captured = new AtomicReference<>();
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                captured.set((HttpServletRequest) req);
            }
        };

        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(captured.get().getHeader("X-User-Roles")).isNull();
        assertThat(captured.get().getHeader("X-User-Id")).isNull();
        assertThat(captured.get().getHeader("X-Correlation-Id")).isEqualTo("corr-123");
    }

    @Test
    void securityAutoConfigurationWiresRedisCheckerWhenAvailableAndFailsClosedOtherwise() {
        WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        WebMvcAutoConfiguration.class,
                        SecurityAutoConfiguration.class,
                        OrderFlowSecurityAutoConfiguration.class
                ))
                .withBean(JsonSecurityErrorHandler.class, () -> mock(JsonSecurityErrorHandler.class))
                .withPropertyValues("orderflow.security.jwt.allow-ephemeral-test-key=true");

        contextRunner
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(ctx -> assertThat(ctx.getBean(TokenRevocationChecker.class))
                        .isInstanceOf(RedisTokenRevocationChecker.class));

        contextRunner
                .withPropertyValues("orderflow.security.jwt.revocation.enabled=true",
                        "orderflow.security.jwt.revocation.fail-closed=true")
                .run(ctx -> {
                    TokenRevocationChecker checker = ctx.getBean(TokenRevocationChecker.class);
                    Jwt sample = jwt("https://auth.orderflow.local", List.of("orderflow-api"), Instant.now().plusSeconds(300), List.of("VIEWER"));
                    assertThat(checker.validate(sample)).isEqualTo(TokenRevocationChecker.REVOCATION_UNAVAILABLE_ERROR);
                });
    }

    private Jwt jwt(String issuer, List<String> aud, Instant exp, List<String> roles) {
        Instant issued = exp.minusSeconds(300);
        return Jwt.withTokenValue("token-val")
                .header("alg", "RS256")
                .jti("jti-1")
                .issuer(issuer)
                .audience(aud)
                .subject("user-1")
                .issuedAt(issued)
                .expiresAt(exp)
                .claim(SecurityConstants.CLAIM_ROLES, roles)
                .claim(SecurityConstants.CLAIM_SESSION_ID, "sid-1")
                .build();
    }
}
