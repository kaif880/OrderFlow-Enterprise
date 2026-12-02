package com.orderflow.gateway;

import com.orderflow.common.contract.CorrelationConstants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Instant;
import java.util.List;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@ActiveProfiles("test")
class OrderFlowGatewayApplicationTests {

    @DynamicPropertySource
    static void jwtProps(DynamicPropertyRegistry registry) {
        registry.add("orderflow.security.jwt.public-key-pem", () -> TestJwtTokens.PUBLIC_KEY_PEM);
    }

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void actuatorHealthReturnsMinimalUpWithoutComponentDetails() {
        webTestClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP")
                .jsonPath("$.components").doesNotExist();
    }

    @Test
    void gatewaySystemInfoRequiresAuthenticationAndReturnsEnvelopeWithValidJwt() {
        webTestClient.get().uri("/api/v1/system/info")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.error.code").isEqualTo("UNAUTHORIZED");

        String viewerJwt = validJwt(List.of("VIEWER"));
        webTestClient.get().uri("/api/v1/system/info")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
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
    void platformServicesHealthRequiresAuthAndReportsHonestUnreachableWhenOffline() {
        webTestClient.get().uri("/api/v1/platform/services-health")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.error.code").isEqualTo("UNAUTHORIZED");

        String viewerJwt = validJwt(List.of("VIEWER"));
        webTestClient.get().uri("/api/v1/platform/services-health")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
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
    void actuatorInfoEnforcesAdminRoleAndDeniesViewer() {
        String viewerJwt = validJwt(List.of("VIEWER"));
        webTestClient.get().uri("/actuator/info")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.error.code").isEqualTo("FORBIDDEN");

        String adminJwt = validJwt(List.of("ADMIN"));
        webTestClient.get().uri("/actuator/info")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void protectedEndpointsReturnUnauthorizedEnvelopeWhenUnauthenticated() {
        webTestClient.get().uri("/api/v1/orders")
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Id", "spoofed-id")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.error.code").isEqualTo("UNAUTHORIZED");
    }

    private String validJwt(List<String> roles) {
        return TestJwtTokens.signRs256(
                "https://auth.orderflow.local",
                "orderflow-api",
                Instant.now().plusSeconds(300),
                roles,
                null,
                null
        );
    }
}
