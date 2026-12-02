package com.orderflow.gateway;

import com.orderflow.gateway.config.GatewayJwtProperties;
import com.orderflow.gateway.config.GatewayPlatformProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({GatewayPlatformProperties.class, GatewayJwtProperties.class})
public class OrderFlowGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderFlowGatewayApplication.class, args);
    }
}
