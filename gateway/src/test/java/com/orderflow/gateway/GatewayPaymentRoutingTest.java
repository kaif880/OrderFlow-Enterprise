package com.orderflow.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@ActiveProfiles("test")
class GatewayPaymentRoutingTest {

    private static final HttpServer DOWNSTREAM_PAYMENT;
    private static final AtomicInteger REQUEST_COUNT = new AtomicInteger();
    private static final AtomicReference<String> LAST_PATH = new AtomicReference<>();
    private static final AtomicReference<Boolean> SPOOFED_HEADERS_PRESENT = new AtomicReference<>(Boolean.FALSE);

    static {
        try {
            DOWNSTREAM_PAYMENT = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            DOWNSTREAM_PAYMENT.createContext("/api/v1/payments", exchange -> {
                REQUEST_COUNT.incrementAndGet();
                LAST_PATH.set(exchange.getRequestURI().getPath());
                boolean spoofed = exchange.getRequestHeaders().containsKey("X-User-Roles")
                        || exchange.getRequestHeaders().containsKey("X-User-Id");
                SPOOFED_HEADERS_PRESENT.set(spoofed);

                byte[] payload = "{\"success\":true,\"data\":{\"totalPayments\":0}}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                exchange.sendResponseHeaders(200, payload.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(payload);
                }
            });
            DOWNSTREAM_PAYMENT.start();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start mock payment upstream server", ex);
        }
    }

    @AfterAll
    static void stopServer() {
        DOWNSTREAM_PAYMENT.stop(0);
    }

    @DynamicPropertySource
    static void gatewayProperties(DynamicPropertyRegistry registry) {
        registry.add("orderflow.security.jwt.public-key-pem", () -> TestJwtTokens.PUBLIC_KEY_PEM);
        registry.add("ORDERFLOW_PAYMENT_HOST", () -> "localhost");
        registry.add("ORDERFLOW_PAYMENT_PORT", () -> Integer.toString(DOWNSTREAM_PAYMENT.getAddress().getPort()));
    }

    @Autowired
    private WebTestClient webTestClient;

    @LocalServerPort
    private int port;

    @Test
    void routesAuthenticatedPaymentApiStrippingSpoofedHeadersAndBlocksInternalEndpoints() {
        webTestClient.get().uri("/api/v1/payments/summary")
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Id", "spoof-user")
                .exchange()
                .expectStatus().isUnauthorized();

        assertThat(REQUEST_COUNT.get()).isZero();

        String adminJwt = TestJwtTokens.signRs256(
                "https://auth.orderflow.local",
                "orderflow-api",
                Instant.now().plusSeconds(300),
                List.of("ADMIN"),
                null,
                null
        );

        // External Gateway access to all service-internal endpoints is strictly blocked even with ADMIN JWT
        for (String blockedPath : List.of(
                "/api/v1/payments/internal/by-order/11111111-1111-1111-1111-111111111111",
                "/api/v1/orders/internal/11111111-1111-1111-1111-111111111111/payment-context",
                "/api/v1/inventory/internal/health"
        )) {
            webTestClient.get().uri("http://localhost:" + port + blockedPath)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                    .exchange()
                    .expectStatus().isForbidden();
        }
        assertThat(REQUEST_COUNT.get()).isZero();

        String financeJwt = TestJwtTokens.signRs256(
                "https://auth.orderflow.local",
                "orderflow-api",
                Instant.now().plusSeconds(300),
                List.of("FINANCE_MANAGER"),
                null,
                null
        );

        webTestClient.get().uri("http://localhost:" + port + "/api/v1/payments/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt)
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Id", "spoof-user")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.success").isEqualTo(true);

        assertThat(REQUEST_COUNT.get()).isEqualTo(1);
        assertThat(LAST_PATH.get()).isEqualTo("/api/v1/payments/summary");
        assertThat(SPOOFED_HEADERS_PRESENT.get()).isFalse();
    }
}
