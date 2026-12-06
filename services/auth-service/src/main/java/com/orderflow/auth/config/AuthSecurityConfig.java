package com.orderflow.auth.config;

import com.orderflow.auth.security.RsaKeyProvider;
import com.orderflow.auth.service.SecurityAuditService;
import com.orderflow.common.web.JsonSecurityErrorHandler;
import com.orderflow.common.web.security.OrderFlowJwtProperties;
import com.orderflow.common.web.security.OrderFlowJwtValidators;
import com.orderflow.common.web.security.TokenRevocationChecker;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import com.orderflow.common.contract.MetricsScrapeAccess;
import org.springframework.beans.factory.annotation.Value;
import java.util.Collections;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;
import java.util.UUID;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class AuthSecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public JwtDecoder authJwtDecoder(
            RsaKeyProvider keyProvider,
            OrderFlowJwtProperties jwtProperties,
            TokenRevocationChecker revocationChecker
    ) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(keyProvider.getPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(OrderFlowJwtValidators.buildValidator(jwtProperties, revocationChecker));
        return decoder;
    }

    @Bean
    public SecurityFilterChain authSecurityFilterChain(
            @Value("${orderflow.monitoring.scrape-key:}") String scrapeKey,
            HttpSecurity http,
            JsonSecurityErrorHandler jsonSecurityErrorHandler,
            SecurityAuditService securityAuditService
    ) throws Exception {
        AccessDeniedHandler auditedAccessDeniedHandler = (HttpServletRequest request,
                                                          HttpServletResponse response,
                                                          AccessDeniedException ex) -> {
            recordAccessDenied(request, securityAuditService);
            jsonSecurityErrorHandler.handle(request, response, ex);
        };

        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(jsonSecurityErrorHandler)
                        .accessDeniedHandler(auditedAccessDeniedHandler)
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(
                                OrderFlowJwtValidators.buildJwtAuthenticationConverter()))
                        .authenticationEntryPoint(jsonSecurityErrorHandler)
                        .accessDeniedHandler(auditedAccessDeniedHandler)
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(request -> MetricsScrapeAccess.permits(
                                request.getMethod(), request.getRequestURI(),
                                Collections.list(request.getHeaders(MetricsScrapeAccess.HEADER)), scrapeKey)).permitAll()
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness",
                                "/.well-known/jwks.json",
                                "/api/v1/auth/.well-known/jwks.json"
                        ).permitAll()
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout",
                                "/api/v1/auth/internal/service-token"
                        ).permitAll()
                        .requestMatchers("/api/v1/auth/admin/**").hasRole("ADMIN")
                        .requestMatchers(
                                "/actuator/**",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).hasRole("ADMIN")
                        .requestMatchers("/api/v1/auth/**", "/api/v1/system/**").authenticated()
                        .anyRequest().authenticated()
                )
                .build();
    }

    private void recordAccessDenied(HttpServletRequest request, SecurityAuditService auditService) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        UUID actorId = null;
        String actorEmail = null;
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            try {
                actorId = UUID.fromString(jwt.getSubject());
            } catch (IllegalArgumentException ignored) {
                actorId = null;
            }
            actorEmail = jwt.getClaimAsString("email");
        }
        try {
            auditService.record(
                    "AUTHZ_DENIED",
                    actorId,
                    actorEmail,
                    null,
                    null,
                    "DENIED",
                    "Access denied for " + request.getMethod() + " " + request.getRequestURI(),
                    request.getRemoteAddr(),
                    request.getHeader("User-Agent")
            );
        } catch (Exception ignored) {
            // Never mask 403 response if audit insert fails in slice test
        }
    }
}
