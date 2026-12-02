package com.orderflow.gateway;

import com.orderflow.common.contract.CorrelationConstants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@ActiveProfiles("test")
class OrderFlowGatewayApplicationTests {

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void actuatorHealthReturnsUp() {
        webTestClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void gatewaySystemInfoReturnsStandardEnvelopeAndCorrelationId() {
        webTestClient.get().uri("/api/v1/system/info")
                .header(CorrelationConstants.CORRELATION_ID_HEADER, "gw-test-corr-1")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(CorrelationConstants.CORRELATION_ID_HEADER, "gw-test-corr-1")
                .expectBody()
                .jsonPath("$.success").isEqualTo(true)
                .jsonPath("$.data.serviceName").isEqualTo("api-gateway")
                .jsonPath("$.meta.correlationId").isEqualTo("gw-test-corr-1");
    }

    @Test
    void platformServicesHealthReportsHonestUnreachableWhenServicesAreOffline() {
        webTestClient.get().uri("/api/v1/platform/services-health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.success").isEqualTo(true)
                .jsonPath("$.data.gatewayStatus").isEqualTo("UP")
                .jsonPath("$.data.totalServices").isEqualTo(5)
                .jsonPath("$.data.businessTelemetryAvailable").isEqualTo(false)
                .jsonPath("$.data.services.length()").isEqualTo(5);
    }

    @Test
    void protectedEndpointsReturnUnauthorizedEnvelopeWhenUnauthenticated() {
        webTestClient.get().uri("/api/v1/orders")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.error.code").isEqualTo("UNAUTHORIZED");
    }
}
