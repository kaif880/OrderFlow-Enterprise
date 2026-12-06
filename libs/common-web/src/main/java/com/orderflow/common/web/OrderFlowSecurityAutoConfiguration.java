package com.orderflow.common.web;

import com.orderflow.common.contract.PemKeyUtils;
import com.orderflow.common.contract.MetricsScrapeAccess;
import org.springframework.beans.factory.annotation.Value;
import java.util.Collections;
import com.orderflow.common.web.security.OrderFlowJwtProperties;
import com.orderflow.common.web.security.OrderFlowJwtValidators;
import com.orderflow.common.web.security.RedisTokenRevocationChecker;
import com.orderflow.common.web.security.SecurityExceptionAdvice;
import com.orderflow.common.web.security.TokenRevocationChecker;
import com.orderflow.common.web.security.UntrustedIdentityHeaderFilter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;

/**
 * Default stateless RS256 JWT + RBAC Spring Security configuration for Servlet microservices.
 * Individual services (such as auth-service) can declare their own {@link SecurityFilterChain} bean.
 */
@AutoConfiguration(
        after = OrderFlowWebAutoConfiguration.class,
        afterName = "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"
)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({SecurityFilterChain.class, JwtDecoder.class})
@EnableConfigurationProperties(OrderFlowJwtProperties.class)
@EnableMethodSecurity
public class OrderFlowSecurityAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public UntrustedIdentityHeaderFilter untrustedIdentityHeaderFilter() {
        return new UntrustedIdentityHeaderFilter();
    }

    @Bean
    @ConditionalOnBean(ApiResponseFactory.class)
    @ConditionalOnMissingBean
    public SecurityExceptionAdvice securityExceptionAdvice(ApiResponseFactory responseFactory) {
        return new SecurityExceptionAdvice(responseFactory);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    static class RedisRevocationConfig {
        @Bean
        @ConditionalOnBean(StringRedisTemplate.class)
        @ConditionalOnMissingBean(TokenRevocationChecker.class)
        public TokenRevocationChecker redisTokenRevocationChecker(
                StringRedisTemplate redisTemplate,
                OrderFlowJwtProperties properties
        ) {
            return new RedisTokenRevocationChecker(redisTemplate, properties.getRevocation());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingBean(type = "org.springframework.data.redis.core.StringRedisTemplate")
    static class FallbackRevocationConfig {
        @Bean
        @ConditionalOnMissingBean(TokenRevocationChecker.class)
        public TokenRevocationChecker fallbackTokenRevocationChecker(OrderFlowJwtProperties properties) {
            if (properties.getRevocation().isEnabled() && properties.getRevocation().isFailClosed()) {
                return jwt -> TokenRevocationChecker.REVOCATION_UNAVAILABLE_ERROR;
            }
            return jwt -> null;
        }
    }

    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    @ConditionalOnProperty(prefix = "orderflow.security.jwt", name = "enabled", havingValue = "true", matchIfMissing = true)
    public JwtDecoder orderFlowJwtDecoder(
            OrderFlowJwtProperties properties,
            ObjectProvider<TokenRevocationChecker> revocationCheckerProvider
    ) {
        RSAPublicKey publicKey = resolvePublicKey(properties);
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(
                OrderFlowJwtValidators.buildValidator(properties, revocationCheckerProvider.getIfAvailable())
        );
        return decoder;
    }

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain defaultServiceSecurityFilterChain(
            @Value("${orderflow.monitoring.scrape-key:}") String scrapeKey,
            HttpSecurity http,
            JsonSecurityErrorHandler securityErrorHandler
    ) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(securityErrorHandler)
                        .accessDeniedHandler(securityErrorHandler)
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(
                                OrderFlowJwtValidators.buildJwtAuthenticationConverter()))
                        .authenticationEntryPoint(securityErrorHandler)
                        .accessDeniedHandler(securityErrorHandler)
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(request -> MetricsScrapeAccess.permits(
                                request.getMethod(), request.getRequestURI(),
                                Collections.list(request.getHeaders(MetricsScrapeAccess.HEADER)), scrapeKey)).permitAll()
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
                        ).permitAll()
                        .requestMatchers(
                                "/actuator/**",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).hasRole("ADMIN")
                        .requestMatchers("/api/v1/system/**").authenticated()
                        .anyRequest().authenticated()
                )
                .build();
    }

    private RSAPublicKey resolvePublicKey(OrderFlowJwtProperties properties) {
        String pem = PemKeyUtils.loadPemContent(properties.getPublicKeyPem(), properties.getPublicKeyPath());
        if (pem != null) {
            return PemKeyUtils.parsePublicKey(pem);
        }
        if (properties.isAllowEphemeralTestKey()) {
            try {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                KeyPair pair = generator.generateKeyPair();
                return (RSAPublicKey) pair.getPublic();
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException("RSA algorithm unavailable", ex);
            }
        }
        throw new IllegalStateException(
                "Missing RSA public key configuration (orderflow.security.jwt.public-key-pem or public-key-path)");
    }
}
