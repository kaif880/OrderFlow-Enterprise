package com.orderflow.gateway;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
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

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@ActiveProfiles("test")
class GatewayResilienceIntegrationTest {

    private static final HttpServer INVENTORY_UPSTREAM;
    private static final HttpServer ORDER_UPSTREAM;
    private static final AtomicInteger INVENTORY_STATUS = new AtomicInteger(200);
    private static final AtomicInteger INVENTORY_CALL_COUNT = new AtomicInteger(0);
    private static final AtomicInteger ORDER_CALL_COUNT = new AtomicInteger(0);

    static {
        try {
            INVENTORY_UPSTREAM = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            INVENTORY_UPSTREAM.createContext("/api/v1/inventory/products", ex -> {
                INVENTORY_CALL_COUNT.incrementAndGet();
                int st = INVENTORY_STATUS.get();
                byte[] body = st == 200
                        ? "{\"success\":true,\"data\":{\"content\":[]}}".getBytes(StandardCharsets.UTF_8)
                        : ("{\"success\":false,\"error\":{\"code\":\"DOWNSTREAM\",\"message\":\"Simulated failure\"}}")
                        .getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(st, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            });
            INVENTORY_UPSTREAM.createContext("/actuator/health", ex -> {
                byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            });
            INVENTORY_UPSTREAM.start();

            ORDER_UPSTREAM = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            ORDER_UPSTREAM.createContext("/api/v1/incidents", ex -> {
                ORDER_CALL_COUNT.incrementAndGet();
                byte[] body = "{\"success\":true,\"data\":{\"openCount\":1}}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            });
            ORDER_UPSTREAM.createContext("/actuator/health", ex -> {
                byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            });
            ORDER_UPSTREAM.start();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @AfterAll
    static void shutdownServers() {
        INVENTORY_UPSTREAM.stop(0);
        ORDER_UPSTREAM.stop(0);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("orderflow.security.jwt.public-key-pem", () -> TestJwtTokens.PUBLIC_KEY_PEM);
        registry.add("ORDERFLOW_INVENTORY_HOST", () -> "localhost");
        registry.add("ORDERFLOW_INVENTORY_PORT", () -> Integer.toString(INVENTORY_UPSTREAM.getAddress().getPort()));
        registry.add("ORDERFLOW_ORDER_HOST", () -> "localhost");
        registry.add("ORDERFLOW_ORDER_PORT", () -> Integer.toString(ORDER_UPSTREAM.getAddress().getPort()));
        registry.add("orderflow.gateway.circuit-breaker-min-calls", () -> "4");
        registry.add("orderflow.gateway.circuit-breaker-wait-seconds", () -> "5");
        registry.add("orderflow.gateway.circuit-breaker-timeout-ms", () -> "2000");
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ReactiveResilience4JCircuitBreakerFactory cbFactory;

    @BeforeEach
    void resetState() {
        INVENTORY_STATUS.set(200);
        INVENTORY_CALL_COUNT.set(0);
        ORDER_CALL_COUNT.set(0);
        cbFactory.getCircuitBreakerRegistry().find("inventory-service-gw").ifPresent(CircuitBreaker::reset);
    }

    @Test
    void business4xxResponsesDoNotTripGatewayCircuitBreaker() {
        String jwt = TestJwtTokens.signRs256(
                "https://auth.orderflow.local", "orderflow-api",
                Instant.now().plusSeconds(300), List.of("ADMIN"), null, null
        );
        INVENTORY_STATUS.set(409);

        for (int i = 0; i < 6; i++) {
            webTestClient.get().uri("/api/v1/inventory/products")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                    .exchange()
                    .expectStatus().isEqualTo(409);
        }

        CircuitBreaker cb = cbFactory.getCircuitBreakerRegistry().circuitBreaker("inventory-service-gw");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(INVENTORY_CALL_COUNT.get()).isEqualTo(6);
    }

    @Test
    void downstream503OpensGatewayCircuitBreakerReturnsHonest503AndExposesResilienceTelemetry() {
        String jwt = TestJwtTokens.signRs256(
                "https://auth.orderflow.local", "orderflow-api",
                Instant.now().plusSeconds(300), List.of("ADMIN"), null, null
        );
        INVENTORY_STATUS.set(503);

        // First 4 failing calls meet minimumNumberOfCalls=4 at 100% failure rate -> trips OPEN
        for (int i = 0; i < 4; i++) {
            webTestClient.get().uri("/api/v1/inventory/products")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                    .exchange()
                    .expectStatus().isEqualTo(503)
                    .expectBody()
                    .jsonPath("$.success").isEqualTo(false)
                    .jsonPath("$.error.code").isEqualTo("DOWNSTREAM_UNAVAILABLE");
        }

        int callsAfterOpen = INVENTORY_CALL_COUNT.get();
        CircuitBreaker cb = cbFactory.getCircuitBreakerRegistry().circuitBreaker("inventory-service-gw");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // Subsequent calls fail fast via /fallback/inventory-service WITHOUT hitting upstream
        for (int i = 0; i < 3; i++) {
            webTestClient.get().uri("/api/v1/inventory/products")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                    .exchange()
                    .expectStatus().isEqualTo(503)
                    .expectBody()
                    .jsonPath("$.success").isEqualTo(false)
                    .jsonPath("$.error.code").isEqualTo("DOWNSTREAM_UNAVAILABLE");
        }
        assertThat(INVENTORY_CALL_COUNT.get()).isEqualTo(callsAfterOpen);

        // Platform resilience telemetry exposes live OPEN circuit breaker and Incident route works
        webTestClient.get().uri("/api/v1/platform/resilience")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.success").isEqualTo(true)
                .jsonPath("$.data.circuitBreakers[?(@.name=='inventory-service-gw')].state").isEqualTo("OPEN");

        webTestClient.get().uri("/api/v1/incidents/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.data.openCount").isEqualTo(1);
        assertThat(ORDER_CALL_COUNT.get()).isEqualTo(1);

        // Internal incident endpoint blocked at edge
        webTestClient.get().uri("/api/v1/incidents/internal/report")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .exchange()
                .expectStatus().isForbidden();
    }
}
