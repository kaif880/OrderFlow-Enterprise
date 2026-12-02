package com.orderflow.gateway.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI gatewayOpenApi(GatewayPlatformProperties properties) {
        return new OpenAPI()
                .info(new Info()
                        .title("OrderFlow Enterprise API Gateway")
                        .version(properties.getVersion())
                        .description("Edge routing, correlation propagation, and live platform health endpoints (" + properties.getPhase() + ")")
                        .contact(new Contact().name("OrderFlow Enterprise Engineering")));
    }
}
