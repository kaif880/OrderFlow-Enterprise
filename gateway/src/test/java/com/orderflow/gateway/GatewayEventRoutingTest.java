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

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@ActiveProfiles("test")
class GatewayEventRoutingTest {

    private static final HttpServer MOCK_DOWNSTREAM;
    private static final AtomicInteger EVENTS_HITS = new AtomicInteger();
    private static final AtomicInteger NOTIF_HITS = new AtomicInteger();

    static {
        try {
            MOCK_DOWNSTREAM = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            MOCK_DOWNSTREAM.createContext("/api/v1/events", exchange -> {
                EVENTS_HITS.incrementAndGet();
                byte[] payload = "{\"success\":true,\"data\":{\"totalSagas\":1}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                exchange.sendResponseHeaders(200, payload.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(payload);
                }
            });
            MOCK_DOWNSTREAM.createContext("/api/v1/notifications", exchange -> {
                NOTIF_HITS.incrementAndGet();
                byte[] payload = "{\"success\":true,\"data\":{\"totalNotifications\":1}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                exchange.sendResponseHeaders(200, payload.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(payload);
                }
            });
            MOCK_DOWNSTREAM.start();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start mock event/notification server", ex);
        }
    }

    @AfterAll
    static void shutdown() {
        MOCK_DOWNSTREAM.stop(0);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        int port = MOCK_DOWNSTREAM.getAddress().getPort();
        registry.add("orderflow.security.jwt.public-key-pem", () -> TestJwtTokens.PUBLIC_KEY_PEM);
        registry.add("ORDERFLOW_ORDER_HOST", () -> "localhost");
        registry.add("ORDERFLOW_ORDER_PORT", () -> String.valueOf(port));
        registry.add("ORDERFLOW_NOTIFICATION_HOST", () -> "localhost");
        registry.add("ORDERFLOW_NOTIFICATION_PORT", () -> String.valueOf(port));
    }

    @Autowired
    private WebTestClient webTestClient;

    @LocalServerPort
    private int port;

    @Test
    void routesEventsAndNotificationsWithAuthentication() {
        webTestClient.get().uri("/api/v1/events/summary")
                .exchange()
                .expectStatus().isUnauthorized();

        String opsJwt = TestJwtTokens.signRs256(
                "https://auth.orderflow.local",
                "orderflow-api",
                Instant.now().plusSeconds(300),
                List.of("OPERATIONS_MANAGER"),
                null,
                null
        );

        webTestClient.get().uri("http://localhost:" + port + "/api/v1/events/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsJwt)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.success").isEqualTo(true);

        webTestClient.get().uri("http://localhost:" + port + "/api/v1/notifications/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsJwt)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.success").isEqualTo(true);

        assertThat(EVENTS_HITS.get()).isEqualTo(1);
        assertThat(NOTIF_HITS.get()).isEqualTo(1);
    }
}
