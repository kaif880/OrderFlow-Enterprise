package com.orderflow.gateway;

import com.orderflow.common.contract.SecurityConstants;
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
class GatewayInventoryRoutingTest {

    private static final HttpServer DOWNSTREAM_INVENTORY;
    private static final AtomicInteger REQUEST_COUNT = new AtomicInteger();
    private static final AtomicReference<String> LAST_PATH = new AtomicReference<>();
    private static final AtomicReference<Boolean> SPOOFED_HEADERS_PRESENT = new AtomicReference<>(Boolean.FALSE);
    private static final AtomicReference<String> FORWARDED_AUTH = new AtomicReference<>();

    static {
        try {
            DOWNSTREAM_INVENTORY = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            DOWNSTREAM_INVENTORY.createContext("/api/v1/inventory", exchange -> {
                REQUEST_COUNT.incrementAndGet();
                LAST_PATH.set(exchange.getRequestURI().getPath());
                FORWARDED_AUTH.set(exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION));
                boolean spoofed = false;
                for (String headerName : SecurityConstants.UNTRUSTED_IDENTITY_HEADERS) {
                    if (exchange.getRequestHeaders().containsKey(headerName)) {
                        spoofed = true;
                        break;
                    }
                }
                SPOOFED_HEADERS_PRESENT.set(spoofed);

                byte[] payload = "{\"success\":true,\"data\":{\"totalProducts\":0}}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                exchange.sendResponseHeaders(200, payload.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(payload);
                }
            });
            DOWNSTREAM_INVENTORY.start();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start mock inventory upstream server", ex);
        }
    }

    @AfterAll
    static void stopServer() {
        DOWNSTREAM_INVENTORY.stop(0);
    }

    @DynamicPropertySource
    static void gatewayProperties(DynamicPropertyRegistry registry) {
        registry.add("orderflow.security.jwt.public-key-pem", () -> TestJwtTokens.PUBLIC_KEY_PEM);
        registry.add("ORDERFLOW_INVENTORY_HOST", () -> "localhost");
        registry.add("ORDERFLOW_INVENTORY_PORT", () -> Integer.toString(DOWNSTREAM_INVENTORY.getAddress().getPort()));
    }

    @Autowired
    private WebTestClient webTestClient;

    @LocalServerPort
    private int port;

    @Test
    void routesAuthenticatedInventoryRequestsStrippingSpoofedHeadersAndBlocksAnonymous() {
        webTestClient.get().uri("/api/v1/inventory/summary")
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Id", "spoof-user")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.success").isEqualTo(false)
                .jsonPath("$.error.code").isEqualTo("UNAUTHORIZED");

        assertThat(REQUEST_COUNT.get()).isZero();

        webTestClient.options().uri("http://localhost:" + port + "/api/v1/inventory/stock/receive")
                .header(HttpHeaders.ORIGIN, "http://localhost:5174")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization, Content-Type")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5174");

        String jwt = TestJwtTokens.signRs256(
                "https://auth.orderflow.local",
                "orderflow-api",
                Instant.now().plusSeconds(300),
                List.of("INVENTORY_MANAGER"),
                null,
                null
        );

        webTestClient.get().uri("/api/v1/inventory/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Id", "spoof-user")
                .header("X-User-Email", "spoof@attacker.local")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.success").isEqualTo(true);

        assertThat(REQUEST_COUNT.get()).isEqualTo(1);
        assertThat(LAST_PATH.get()).isEqualTo("/api/v1/inventory/summary");
        assertThat(SPOOFED_HEADERS_PRESENT.get()).isFalse();
        assertThat(FORWARDED_AUTH.get()).isEqualTo("Bearer " + jwt);
    }
}
