package com.orderflow.gateway;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderflow.common.contract.RevocationKeys;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.gateway.config.GatewayJwtProperties;
import com.orderflow.gateway.service.ReactiveTokenRevocationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@ActiveProfiles("test")
class GatewaySecurityIntegrationTest {

    @DynamicPropertySource
    static void jwtProps(DynamicPropertyRegistry registry) {
        registry.add("orderflow.security.jwt.public-key-pem", () -> TestJwtTokens.PUBLIC_KEY_PEM);
    }

    @Autowired
    private WebTestClient webTestClient;

    @LocalServerPort
    private int port;

    @Test
    void rejectsExpiredWrongIssuerWrongAudienceHs256AndUntrustedSignedTokens() throws Exception {
        String expired = TestJwtTokens.signRs256(
                "https://auth.orderflow.local", "orderflow-api", Instant.now().minusSeconds(120), List.of("ADMIN"), null, null);
        assertUnauthorized(expired);

        String wrongIssuer = TestJwtTokens.signRs256(
                "https://rogue-auth.local", "orderflow-api", Instant.now().plusSeconds(300), List.of("ADMIN"), null, null);
        assertUnauthorized(wrongIssuer);

        String wrongAudience = TestJwtTokens.signRs256(
                "https://auth.orderflow.local", "wrong-audience", Instant.now().plusSeconds(300), List.of("ADMIN"), null, null);
        assertUnauthorized(wrongAudience);

        String hs256 = TestJwtTokens.signHs256("https://auth.orderflow.local", "orderflow-api");
        assertUnauthorized(hs256);

        KeyPair foreignKeys = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        SignedJWT foreignSigned = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder()
                        .jwtID(UUID.randomUUID().toString())
                        .issuer("https://auth.orderflow.local")
                        .audience("orderflow-api")
                        .subject("00000000-0000-4000-8000-000000000001")
                        .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                        .claim(SecurityConstants.CLAIM_ROLES, List.of("ADMIN"))
                        .claim(SecurityConstants.CLAIM_SESSION_ID, UUID.randomUUID().toString())
                        .build()
        );
        foreignSigned.sign(new RSASSASigner((RSAPrivateKey) foreignKeys.getPrivate()));
        assertUnauthorized(foreignSigned.serialize());
    }

    @Test
    void corsAllowsConfiguredFrontendOriginWithCredentialsAndRejectsUntrustedOrigin() {
        String preflightUrl = "http://localhost:" + port + "/api/v1/auth/login";
        webTestClient.options().uri(preflightUrl)
                .header(HttpHeaders.ORIGIN, "http://localhost:5174")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Content-Type, X-XSRF-TOKEN")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5174")
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");

        webTestClient.options().uri(preflightUrl)
                .header(HttpHeaders.ORIGIN, "https://attacker.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void reactiveRevocationServiceBlocksRevokedTokensAndFailsClosedOnRedisOutage() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ReactiveValueOperations<String, String> ops = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        @SuppressWarnings("unchecked")
        ObjectProvider<ReactiveStringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);

        GatewayJwtProperties props = new GatewayJwtProperties();
        props.getRevocation().setEnabled(true);
        props.getRevocation().setFailClosed(true);

        ReactiveTokenRevocationService service = new ReactiveTokenRevocationService(provider, props);
        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .jti("jti-abc")
                .subject("user-123")
                .issuedAt(Instant.now().minusSeconds(5))
                .expiresAt(Instant.now().plusSeconds(300))
                .claim(SecurityConstants.CLAIM_SESSION_ID, "sid-xyz")
                .claim(SecurityConstants.CLAIM_ROLES, List.of("VIEWER"))
                .build();

        List<String> keys = List.of(
                RevocationKeys.jtiKey("jti-abc"),
                RevocationKeys.sessionKey("sid-xyz"),
                RevocationKeys.userMinIatKey("user-123")
        );

        when(ops.multiGet(keys)).thenReturn(Mono.just(Arrays.asList(null, null, null)));
        StepVerifier.create(service.assertNotRevoked(jwt))
                .expectNext(jwt)
                .verifyComplete();

        when(ops.multiGet(keys)).thenReturn(Mono.just(Arrays.asList("revoked", null, null)));
        StepVerifier.create(service.assertNotRevoked(jwt))
                .expectError(JwtValidationException.class)
                .verify();

        when(ops.multiGet(anyList())).thenReturn(Mono.error(new RuntimeException("Redis unreachable")));
        StepVerifier.create(service.assertNotRevoked(jwt))
                .expectErrorSatisfies(err -> {
                    assertThat(err).isInstanceOf(OAuth2AuthenticationException.class);
                    assertThat(((OAuth2AuthenticationException) err).getError().getErrorCode())
                            .isEqualTo("revocation_unavailable");
                })
                .verify();

        props.getRevocation().setFailClosed(false);
        StepVerifier.create(service.assertNotRevoked(jwt))
                .expectNext(jwt)
                .verifyComplete();
    }

    private void assertUnauthorized(String token) {
        webTestClient.get().uri("/api/v1/system/info")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.error.code").isEqualTo("UNAUTHORIZED");
    }
}
