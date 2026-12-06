package com.orderflow.gateway.config;

import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PemKeyUtils;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.contract.SecurityRole;
import com.orderflow.gateway.filter.GatewayResponseHelper;
import com.orderflow.gateway.service.ReactiveTokenRevocationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import com.orderflow.common.contract.MetricsScrapeAccess;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher.MatchResult;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import reactor.core.publisher.Flux;

import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Stateless RS256 JWT + RBAC WebFlux security configuration for the API Gateway.
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    @Bean
    public ReactiveJwtDecoder gatewayReactiveJwtDecoder(
            GatewayJwtProperties properties,
            ReactiveTokenRevocationService revocationService
    ) {
        RSAPublicKey publicKey = resolvePublicKey(properties);
        NimbusReactiveJwtDecoder delegate = NimbusReactiveJwtDecoder.withPublicKey(publicKey)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();

        OAuth2TokenValidator<Jwt> validator = new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ofSeconds(properties.getClockSkewSeconds())),
                new JwtIssuerValidator(properties.getIssuer()),
                jwt -> {
                    List<String> aud = jwt.getAudience();
                    if (aud == null || !aud.contains(properties.getAudience())) {
                        return OAuth2TokenValidatorResult.failure(
                                new OAuth2Error("invalid_token", "Token missing required audience", null));
                    }
                    if (jwt.getSubject() == null || jwt.getSubject().isBlank()
                            || jwt.getId() == null || jwt.getId().isBlank()
                            || jwt.getClaimAsString(SecurityConstants.CLAIM_SESSION_ID) == null) {
                        return OAuth2TokenValidatorResult.failure(
                                new OAuth2Error("invalid_token", "Token missing required session claims", null));
                    }
                    return OAuth2TokenValidatorResult.success();
                }
        );
        delegate.setJwtValidator(validator);

        return token -> delegate.decode(token).flatMap(revocationService::assertNotRevoked);
    }

    @Bean
    public ReactiveJwtAuthenticationConverter reactiveJwtAuthenticationConverter() {
        ReactiveJwtAuthenticationConverter converter = new ReactiveJwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            List<String> roles = jwt.getClaimAsStringList(SecurityConstants.CLAIM_ROLES);
            if (roles == null) {
                return Flux.empty();
            }
            return Flux.fromIterable(roles)
                    .map(r -> SecurityRole.fromString(r).map(SecurityRole::authority).orElse(null))
                    .filter(Objects::nonNull)
                    .map(SimpleGrantedAuthority::new)
                    .cast(GrantedAuthority.class);
        });
        return converter;
    }

    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(
            @Value("${orderflow.monitoring.scrape-key:}") String scrapeKey,
            ServerHttpSecurity http,
            GatewayResponseHelper responseHelper,
            CorsConfigurationSource corsConfigurationSource,
            ReactiveJwtDecoder jwtDecoder,
            ReactiveJwtAuthenticationConverter jwtAuthenticationConverter
    ) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((exchange, ex) -> {
                            if (ex instanceof OAuth2AuthenticationException oauthEx
                                    && "revocation_unavailable".equals(oauthEx.getError().getErrorCode())) {
                                return responseHelper.writeJsonError(
                                        exchange,
                                        HttpStatus.SERVICE_UNAVAILABLE,
                                        ErrorCode.DOWNSTREAM_UNAVAILABLE,
                                        "Token revocation store unavailable; failing closed"
                                );
                            }
                            return responseHelper.writeJsonError(
                                    exchange,
                                    HttpStatus.UNAUTHORIZED,
                                    ErrorCode.UNAUTHORIZED,
                                    "Valid Bearer JWT required"
                            );
                        })
                        .accessDeniedHandler((exchange, ex) ->
                                responseHelper.writeJsonError(
                                        exchange,
                                        HttpStatus.FORBIDDEN,
                                        ErrorCode.FORBIDDEN,
                                        null
                                ))
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .jwtDecoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint((exchange, ex) -> {
                            if (ex instanceof OAuth2AuthenticationException oauthEx
                                    && "revocation_unavailable".equals(oauthEx.getError().getErrorCode())) {
                                return responseHelper.writeJsonError(
                                        exchange,
                                        HttpStatus.SERVICE_UNAVAILABLE,
                                        ErrorCode.DOWNSTREAM_UNAVAILABLE,
                                        "Token revocation store unavailable; failing closed"
                                );
                            }
                            return responseHelper.writeJsonError(
                                    exchange,
                                    HttpStatus.UNAUTHORIZED,
                                    ErrorCode.UNAUTHORIZED,
                                    "Valid Bearer JWT required"
                            );
                        })
                        .accessDeniedHandler((exchange, ex) ->
                                responseHelper.writeJsonError(
                                        exchange,
                                        HttpStatus.FORBIDDEN,
                                        ErrorCode.FORBIDDEN,
                                        null
                                ))
                )
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .matchers(exchange -> MetricsScrapeAccess.permits(
                                exchange.getRequest().getMethod().name(),
                                exchange.getRequest().getURI().getRawPath(),
                                exchange.getRequest().getHeaders().get(MetricsScrapeAccess.HEADER), scrapeKey)
                                ? MatchResult.match() : MatchResult.notMatch()).permitAll()
                        .pathMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness",
                                "/.well-known/jwks.json",
                                "/api/v1/auth/.well-known/jwks.json",
                                "/fallback/**"
                        ).permitAll()
                        .pathMatchers(
                                HttpMethod.POST,
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout"
                        ).permitAll()
                        .pathMatchers(
                                "/api/v1/auth/internal/**",
                                "/api/v1/orders/internal/**",
                                "/api/v1/payments/internal/**",
                                "/api/v1/inventory/internal/**",
                                "/api/v1/incidents/internal/**"
                        ).denyAll()
                        .pathMatchers(
                                "/api/v1/auth/admin/**",
                                "/api/v1/platform/monitoring",
                                "/actuator/**",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/webjars/**",
                                "/services/*/actuator/info",
                                "/services/*/actuator/prometheus",
                                "/services/*/v3/api-docs/**"
                        ).hasRole("ADMIN")
                        .pathMatchers(
                                "/api/v1/platform/**",
                                "/api/v1/system/**",
                                "/api/v1/*/system/**",
                                "/services/*/api/v1/system/**",
                                "/services/*/actuator/health",
                                "/services/*/actuator/health/**"
                        ).authenticated()
                        .anyExchange().authenticated()
                )
                .build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(GatewayPlatformProperties properties) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(properties.getCorsAllowedOrigins());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "X-Correlation-Id",
                "X-Requested-With",
                SecurityConstants.CSRF_HEADER_NAME
        ));
        configuration.setExposedHeaders(List.of("X-Correlation-Id"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    private RSAPublicKey resolvePublicKey(GatewayJwtProperties properties) {
        String pem = PemKeyUtils.loadPemContent(properties.getPublicKeyPem(), properties.getPublicKeyPath());
        if (pem != null) {
            return PemKeyUtils.parsePublicKey(pem);
        }
        if (properties.isAllowEphemeralTestKey()) {
            try {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                return (RSAPublicKey) generator.generateKeyPair().getPublic();
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException("RSA unavailable", ex);
            }
        }
        throw new IllegalStateException(
                "Missing RSA public key configuration for API Gateway (orderflow.security.jwt.public-key-pem or public-key-path)");
    }
}
