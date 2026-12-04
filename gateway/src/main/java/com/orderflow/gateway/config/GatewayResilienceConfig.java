package com.orderflow.gateway.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JConfigBuilder;
import org.springframework.cloud.client.circuitbreaker.Customizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Configures reactive Resilience4j circuit breakers and time limiters for Spring Cloud Gateway routes.
 */
@Configuration
public class GatewayResilienceConfig {

    @Bean
    public Customizer<ReactiveResilience4JCircuitBreakerFactory> gatewayCircuitBreakerCustomizer(
            @Value("${orderflow.gateway.circuit-breaker-timeout-ms:8000}") long timeoutMs,
            @Value("${orderflow.gateway.circuit-breaker-wait-seconds:15}") long waitOpenSeconds,
            @Value("${orderflow.gateway.circuit-breaker-min-calls:5}") int minCalls
    ) {
        return factory -> factory.configureDefault(id -> new Resilience4JConfigBuilder(id)
                .circuitBreakerConfig(CircuitBreakerConfig.custom()
                        .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                        .slidingWindowSize(10)
                        .minimumNumberOfCalls(Math.max(1, minCalls))
                        .failureRateThreshold(50.0f)
                        .waitDurationInOpenState(Duration.ofSeconds(Math.max(1, waitOpenSeconds)))
                        .permittedNumberOfCallsInHalfOpenState(3)
                        .automaticTransitionFromOpenToHalfOpenEnabled(true)
                        .build())
                .timeLimiterConfig(TimeLimiterConfig.custom()
                        .timeoutDuration(Duration.ofMillis(Math.max(500, timeoutMs)))
                        .build())
                .build());
    }
}
