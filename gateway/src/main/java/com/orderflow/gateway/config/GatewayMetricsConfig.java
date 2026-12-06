package com.orderflow.gateway.config;

import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GatewayMetricsConfig {
    @Bean
    MeterFilter gatewayHttpUriLimit() {
        return MeterFilter.maximumAllowableTags("http.server.requests", "uri", 75, MeterFilter.deny());
    }
}
