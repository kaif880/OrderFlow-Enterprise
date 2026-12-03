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
class GatewayOrderRoutingTest {

    private static final HttpServer DOWNSTREAM_ORDER;
    private static final AtomicInteger REQUEST_COUNT = new AtomicInteger();
    private static final AtomicReference<String> LAST_PATH = new AtomicReference<>();
    private static final AtomicReference<Boolean> SPOOFED_HEADERS_PRESENT = new AtomicReference<>(Boolean.FALSE);

    static {
        try {
            DOWNSTREAM_ORDER = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            DOWNSTREAM_ORDER.createContext("/api/v1/orders", exchange -> {
                REQUEST_COUNT.incrementAndGet();
                LAST_PATH.set(exchange.getRequestURI().getPath());
                boolean spoofed = exchange.getRequestHeaders().containsKey("X-User-Roles")
                        || exchange.getRequestHeaders().containsKey("X-User-Id");
                SPOOFED_HEADERS_PRESENT.set(spoofed);

                byte[] payload = "{\"success\":true,\"data\":{\"totalOrders\":0}}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                exchange.sendResponseHeaders(200, payload.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(payload);
                }
            });
            DOWNSTREAM_ORDER.start();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start mock order upstream server", ex);
        }
    }

    @AfterAll
    static void stopServer() {
        DOWNSTREAM_ORDER.stop(0);
    }

    @DynamicPropertySource
    static void gatewayProperties(DynamicPropertyRegistry registry) {
        registry.add("orderflow.security.jwt.public-key-pem", () -> TestJwtTokens.PUBLIC_KEY_PEM);
        registry.add("ORDERFLOW_ORDER_HOST", () -> "localhost");
        registry.add("ORDERFLOW_ORDER_PORT", () -> Integer.toString(DOWNSTREAM_ORDER.getAddress().getPort()));
    }

    @Autowired
    private WebTestClient webTestClient;

    @LocalServerPort
    private int port;

    @Test
    void routesAuthenticatedOrderApiStrippingSpoofedHeadersAndBlocksInternalAuthEdge() {
        webTestClient.get().uri("/api/v1/orders/summary")
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Id", "spoof-user")
                .exchange()
                .expectStatus().isUnauthorized();

        assertThat(REQUEST_COUNT.get()).isZero();

        String jwt = TestJwtTokens.signRs256(
                "https://auth.orderflow.local",
                "orderflow-api",
                Instant.now().plusSeconds(300),
                List.of("OPERATIONS_MANAGER"),
                null,
                null
        );

        // External Gateway access to internal service-token endpoint is strictly denied even with valid JWT
        webTestClient.post().uri("http://localhost:" + port + "/api/v1/auth/internal/service-token")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.get().uri("/api/v1/orders/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Id", "spoof-user")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.success").isEqualTo(true);

        assertThat(REQUEST_COUNT.get()).isEqualTo(1);
        assertThat(LAST_PATH.get()).isEqualTo("/api/v1/orders/summary");
        assertThat(SPOOFED_HEADERS_PRESENT.get()).isFalse();
    }
}
