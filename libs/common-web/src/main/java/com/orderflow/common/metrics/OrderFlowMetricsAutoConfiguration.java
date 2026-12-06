package com.orderflow.common.metrics;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class OrderFlowMetricsAutoConfiguration {

    @Bean
    MeterFilter orderFlowHttpUriLimit() {
        return MeterFilter.maximumAllowableTags("http.server.requests", "uri", 75, MeterFilter.deny());
    }

    @Bean
    MeterBinder orderFlowCircuitBreakerMeters(ObjectProvider<CircuitBreakerRegistry> registries) {
        return registry -> registries.ifAvailable(breakers ->
                TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(breakers).bindTo(registry));
    }
}
