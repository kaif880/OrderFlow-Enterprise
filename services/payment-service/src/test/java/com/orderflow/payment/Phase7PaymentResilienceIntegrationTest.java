package com.orderflow.payment;

import com.orderflow.payment.client.OrderClient;
import com.orderflow.payment.client.OrderClientException;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class Phase7PaymentResilienceIntegrationTest {

    private static final HttpServer MOCK_ORDER_AND_AUTH;
    private static final AtomicInteger ORDER_HTTP_STATUS = new AtomicInteger(200);
    private static final AtomicInteger ORDER_CALL_COUNT = new AtomicInteger(0);

    static {
        try {
            MOCK_ORDER_AND_AUTH = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            MOCK_ORDER_AND_AUTH.createContext("/api/v1/auth/internal/service-token", ex -> {
                byte[] body = """
                        {"success":true,"data":{"tokenType":"Bearer","accessToken":"pay-jwt","expiresInSeconds":300,"scopes":["PAYMENT_ORCHESTRATION"]}}
                        """.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            });
            MOCK_ORDER_AND_AUTH.createContext("/api/v1/orders/internal/", ex -> {
                ORDER_CALL_COUNT.incrementAndGet();
                int st = ORDER_HTTP_STATUS.get();
                byte[] body = switch (st) {
                    case 409 -> """
                            {"success":false,"error":{"code":"CONFLICT","message":"Order state conflict"}}
                            """.getBytes(StandardCharsets.UTF_8);
                    case 200 -> """
                            {"success":true,"data":{"orderId":"00000000-0000-4000-8000-000000000001","orderNumber":"ORD-1","customerId":"00000000-0000-4000-8000-000000000002","status":"AWAITING_PAYMENT","currency":"USD","totalAmount":"100.00"}}
                            """.getBytes(StandardCharsets.UTF_8);
                    default -> """
                            {"success":false,"error":{"code":"DOWNSTREAM_UNAVAILABLE","message":"Simulated 503 outage"}}
                            """.getBytes(StandardCharsets.UTF_8);
                };
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(st, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            });
            MOCK_ORDER_AND_AUTH.start();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @AfterAll
    static void stopMock() {
        MOCK_ORDER_AND_AUTH.stop(0);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        int port = MOCK_ORDER_AND_AUTH.getAddress().getPort();
        registry.add("orderflow.payment.order.base-url", () -> "http://localhost:" + port);
        registry.add("orderflow.payment.order.sync-max-attempts", () -> "2");
        registry.add("orderflow.payment.order.sync-retry-delay-ms", () -> "15");
        registry.add("orderflow.payment.service-auth.auth-base-url", () -> "http://localhost:" + port);
        registry.add("orderflow.payment.service-auth.client-secret", () -> "pay-secret");
    }

    @Autowired private OrderClient orderClient;
    @Autowired private CircuitBreakerRegistry cbRegistry;

    @BeforeEach
    void resetBreaker() {
        ORDER_HTTP_STATUS.set(200);
        ORDER_CALL_COUNT.set(0);
        cbRegistry.circuitBreaker("order-service").reset();
    }

    @Test
    void orderClientIgnores4xxAndTripsCircuitBreakerOpenOnTransient503() {
        // 409 Conflict from Order Service MUST NOT trip the CircuitBreaker
        ORDER_HTTP_STATUS.set(409);
        for (int i = 0; i < 6; i++) {
            UUID oid = UUID.randomUUID();
            assertThatThrownBy(() -> orderClient.getPaymentContext(oid))
                    .isInstanceOf(OrderClientException.class)
                    .satisfies(ex -> assertThat(((OrderClientException) ex).isRetryable()).isFalse());
        }
        CircuitBreaker cb = cbRegistry.circuitBreaker("order-service");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Transient 503 outage trips order-service CircuitBreaker OPEN and stops retries immediately
        ORDER_HTTP_STATUS.set(503);
        ORDER_CALL_COUNT.set(0);
        for (int i = 0; i < 4; i++) {
            UUID oid = UUID.randomUUID();
            assertThatThrownBy(() -> orderClient.getPaymentContext(oid))
                    .isInstanceOf(OrderClientException.class);
        }
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int callsWhenOpened = ORDER_CALL_COUNT.get();

        // Fail-fast call while OPEN makes zero outbound HTTP requests
        assertThatThrownBy(() -> orderClient.getPaymentContext(UUID.randomUUID()))
                .isInstanceOf(OrderClientException.class)
                .satisfies(ex -> assertThat(((OrderClientException) ex).isCircuitBreakerOpen()).isTrue());
        assertThat(ORDER_CALL_COUNT.get()).isEqualTo(callsWhenOpened);
    }
}
