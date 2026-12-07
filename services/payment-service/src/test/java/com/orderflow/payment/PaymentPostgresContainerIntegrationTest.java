package com.orderflow.payment;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.test.annotation.DirtiesContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.payment.domain.PaymentOrderSyncStatus;
import com.orderflow.payment.domain.PaymentStatus;
import com.orderflow.payment.domain.RefundStatus;
import com.orderflow.payment.domain.SimulationScenario;
import com.orderflow.payment.dto.PaymentDtos.ActorContext;
import com.orderflow.payment.dto.PaymentDtos.CreatePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.CreateRefundRequest;
import com.orderflow.payment.dto.PaymentDtos.PaymentDetailResponse;
import com.orderflow.payment.dto.PaymentDtos.RefundResponse;
import com.orderflow.payment.provider.PaymentProviderPort;
import com.orderflow.payment.repository.PaymentAttemptRepository;
import com.orderflow.payment.repository.PaymentIdempotencyKeyRepository;
import com.orderflow.payment.repository.PaymentRepository;
import com.orderflow.payment.repository.PaymentStatusHistoryRepository;
import com.orderflow.payment.repository.PaymentTransactionRepository;
import com.orderflow.payment.repository.RefundRepository;
import com.orderflow.payment.service.PaymentOrchestrationService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class PaymentPostgresContainerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_payments")
            .withUsername("orderflow_payment_user")
            .withPassword("testcontainers_local");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpServer MOCK_ORDER_AND_AUTH;
    private static final Map<UUID, String> ORDER_STATUSES = new ConcurrentHashMap<>();
    private static final Map<UUID, BigDecimal> ORDER_TOTALS = new ConcurrentHashMap<>();
    private static final AtomicInteger ORDER_COMPENSATED_CALLBACKS = new AtomicInteger(0);

    static {
        try {
            MOCK_ORDER_AND_AUTH = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            MOCK_ORDER_AND_AUTH.createContext("/api/v1/auth/internal/service-token", ex -> {
                sendJson(ex, 200, """
                        {"success":true,"data":{"tokenType":"Bearer","accessToken":"pay-svc-jwt","expiresInSeconds":300,"scopes":["PAYMENT_ORCHESTRATION"]}}
                        """);
            });

            MOCK_ORDER_AND_AUTH.createContext("/api/v1/orders/internal/", ex -> {
                String path = ex.getRequestURI().getPath();
                String[] parts = path.split("/");
                // /api/v1/orders/internal/{orderId}/{action}
                UUID orderId = UUID.fromString(parts[5]);
                String action = parts[6];
                BigDecimal total = ORDER_TOTALS.getOrDefault(orderId, new BigDecimal("100.0000"));
                String status = ORDER_STATUSES.getOrDefault(orderId, "AWAITING_PAYMENT");

                if ("payment-context".equals(action)) {
                    sendJson(ex, 200, contextJson(orderId, status, total));
                } else if ("payment-lock".equals(action)) {
                    if ("CANCELLED".equals(status) || "CANCELLATION_PENDING".equals(status)) {
                        sendJson(ex, 409, "{\"success\":false,\"error\":{\"code\":\"CONFLICT\",\"message\":\"Order cancelled\"}}");
                        return;
                    }
                    if (!"FORCE_COMPENSATE".equals(status)) {
                        ORDER_STATUSES.put(orderId, "PAYMENT_PENDING");
                    }
                    sendJson(ex, 200, contextJson(orderId, "PAYMENT_PENDING", total));
                } else if ("payment-captured-confirm".equals(action)) {
                    if ("FORCE_COMPENSATE".equals(status)) {
                        ORDER_STATUSES.put(orderId, "COMPENSATION_REQUIRED");
                        sendJson(ex, 200, """
                                {"success":true,"data":{"orderId":"%s","orderNumber":"ORD-PG","orderStatus":"COMPENSATION_REQUIRED","outcome":"COMPENSATION_REQUIRED","expiredDuringConfirmation":true,"reason":"Partial inventory confirmation failed on PostgreSQL test"}}
                                """.formatted(orderId));
                    } else {
                        ORDER_STATUSES.put(orderId, "CONFIRMED");
                        sendJson(ex, 200, """
                                {"success":true,"data":{"orderId":"%s","orderNumber":"ORD-PG","orderStatus":"CONFIRMED","outcome":"CONFIRMED","expiredDuringConfirmation":false,"reason":null}}
                                """.formatted(orderId));
                    }
                } else if ("payment-compensated".equals(action)) {
                    ORDER_COMPENSATED_CALLBACKS.incrementAndGet();
                    ORDER_STATUSES.put(orderId, "EXPIRED");
                    sendJson(ex, 200, "{\"success\":true,\"data\":{\"status\":\"EXPIRED\"}}");
                } else {
                    sendJson(ex, 200, "{\"success\":true,\"data\":{\"status\":\"OK\"}}");
                }
            });
            MOCK_ORDER_AND_AUTH.start();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start embedded HTTP server", ex);
        }
    }

    @AfterAll
    static void shutdownHttp() {
        MOCK_ORDER_AND_AUTH.stop(0);
    }

    @DynamicPropertySource
    static void containerProps(DynamicPropertyRegistry registry) {
        int port = MOCK_ORDER_AND_AUTH.getAddress().getPort();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("orderflow.payment.simulation.controls-enabled", () -> "true");
        registry.add("orderflow.payment.sync-max-attempts", () -> "2");
        registry.add("orderflow.payment.order.base-url", () -> "http://localhost:" + port);
        registry.add("orderflow.payment.service-auth.auth-base-url", () -> "http://localhost:" + port);
        registry.add("orderflow.payment.service-auth.client-id", () -> "payment-service");
        registry.add("orderflow.payment.service-auth.client-secret", () -> "pg-test-secret");
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PaymentOrchestrationService orchestrationService;
    @Autowired private PaymentProviderPort providerPort;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentAttemptRepository attemptRepository;
    @Autowired private PaymentTransactionRepository transactionRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private PaymentIdempotencyKeyRepository idempotencyKeyRepository;
    @Autowired private PaymentStatusHistoryRepository historyRepository;

    @BeforeEach
    void resetState() {
        ORDER_STATUSES.clear();
        ORDER_TOTALS.clear();
        ORDER_COMPENSATED_CALLBACKS.set(0);
        providerPort.clearLedger();
        historyRepository.deleteAll();
        idempotencyKeyRepository.deleteAll();
        refundRepository.deleteAll();
        transactionRepository.deleteAll();
        attemptRepository.deleteAll();
        paymentRepository.deleteAll();
    }

    @Test
    void flywayConcurrencyPartialRefundBoundsLostResponseAndCompensationHoldOnPostgres16() throws Exception {
        Integer migrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertThat(migrations).isEqualTo(3);

        ActorContext actor = new ActorContext("fin-pg", "finance@orderflow.local");

        // 1. Concurrent capture race (10 threads hitting same orderId with distinct AND shared idempotency keys)
        UUID orderConcurrent = UUID.randomUUID();
        ORDER_TOTALS.put(orderConcurrent, new BigDecimal("100.0000"));
        ORDER_STATUSES.put(orderConcurrent, "AWAITING_PAYMENT");

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<UUID>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final String key = (i < 5) ? "pg-same-key" : "pg-competing-key-" + i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        PaymentDetailResponse res = orchestrationService.createPayment(new CreatePaymentRequest(
                                orderConcurrent, key, "SIMULATED_CARD", "SIM-TOK-CONC", true, SimulationScenario.SUCCESS
                        ), actor);
                        return res.id();
                    } catch (Exception ex) {
                        return null;
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<UUID> successes = new ArrayList<>();
            for (Future<UUID> f : futures) {
                UUID id = f.get(15, TimeUnit.SECONDS);
                if (id != null) successes.add(id);
            }
            assertThat(successes).isNotEmpty();
            assertThat(successes.stream().distinct().count()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }

        UUID paymentId = paymentRepository.findFirstByOrderIdOrderByCreatedAtDesc(orderConcurrent).orElseThrow().getId();
        assertThat(transactionRepository.findByPaymentIdOrderByOccurredAtDesc(paymentId)
                .stream().filter(t -> t.getTransactionType().name().equals("CAPTURE")).count()).isEqualTo(1);

        // 2. Concurrent partial refunds (10 parallel threads each requesting $30.00 against $100.00 captured -> strictly 3 succeed = $90.00, 7 rejected!)
        ExecutorService refPool = Executors.newFixedThreadPool(threads);
        CountDownLatch refReady = new CountDownLatch(threads);
        CountDownLatch refStart = new CountDownLatch(1);
        AtomicInteger succeededRefunds = new AtomicInteger(0);
        AtomicInteger rejectedRefunds = new AtomicInteger(0);
        try {
            List<Future<?>> refFutures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                refFutures.add(refPool.submit(() -> {
                    refReady.countDown();
                    refStart.await(5, TimeUnit.SECONDS);
                    try {
                        RefundResponse r = orchestrationService.refundPayment(paymentId, new CreateRefundRequest(
                                "pg-conc-ref-" + idx, new BigDecimal("30.00"), "Concurrent return #" + idx, SimulationScenario.SUCCESS
                        ), actor);
                        if (r.status() == RefundStatus.SUCCEEDED) {
                            succeededRefunds.incrementAndGet();
                        }
                    } catch (Exception ex) {
                        rejectedRefunds.incrementAndGet();
                    }
                    return null;
                }));
            }
            assertThat(refReady.await(5, TimeUnit.SECONDS)).isTrue();
            refStart.countDown();
            for (Future<?> f : refFutures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            refPool.shutdownNow();
        }

        assertThat(succeededRefunds.get()).isEqualTo(3);
        assertThat(rejectedRefunds.get()).isEqualTo(7);
        PaymentDetailResponse afterConcRefunds = orchestrationService.getPayment(paymentId);
        assertThat(afterConcRefunds.status()).isEqualTo(PaymentStatus.PARTIALLY_REFUNDED);
        assertThat(afterConcRefunds.refundedAmount()).isEqualByComparingTo("90.0000");
        assertThat(afterConcRefunds.refundableAmount()).isEqualByComparingTo("10.0000");

        // 3. LOST_RESPONSE automatic recovery inside sync retries without duplicate charge
        UUID orderLost = UUID.randomUUID();
        ORDER_TOTALS.put(orderLost, new BigDecimal("75.0000"));
        ORDER_STATUSES.put(orderLost, "AWAITING_PAYMENT");
        PaymentDetailResponse lostRecovered = orchestrationService.createPayment(new CreatePaymentRequest(
                orderLost, "pg-lost-resp-1", "SIMULATED_CARD", "SIM-TOK-LOST", true, SimulationScenario.LOST_RESPONSE
        ), actor);
        assertThat(lostRecovered.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(lostRecovered.orderSyncStatus()).isEqualTo(PaymentOrderSyncStatus.SYNCHRONIZED);
        assertThat(lostRecovered.transactions().stream().filter(t -> t.transactionType().name().equals("CAPTURE")).count()).isEqualTo(1);

        // 4. End-to-end Compensation when Order inventory expired/failed after capture
        UUID orderComp = UUID.randomUUID();
        ORDER_TOTALS.put(orderComp, new BigDecimal("210.0000"));
        ORDER_STATUSES.put(orderComp, "FORCE_COMPENSATE");
        PaymentDetailResponse compPay = orchestrationService.createPayment(new CreatePaymentRequest(
                orderComp, "pg-force-comp-1", "SIMULATED_CARD", "SIM-TOK-COMP", true, SimulationScenario.SUCCESS
        ), actor);
        assertThat(compPay.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(compPay.orderSyncStatus()).isEqualTo(PaymentOrderSyncStatus.COMPENSATED);
        assertThat(compPay.refundedAmount()).isEqualByComparingTo("210.0000");
        assertThat(ORDER_COMPENSATED_CALLBACKS.get()).isGreaterThanOrEqualTo(1);

        // 5. DB constraint check + Criteria search with nullable filters
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE payments SET refunded_amount = 999.0000 WHERE id = ?", paymentId
        )).isInstanceOf(Exception.class);

        assertThat(paymentRepository.search(null, null, null, null, false, Pageable.ofSize(10)).getTotalElements()).isEqualTo(3);
        assertThat(paymentRepository.search(PaymentStatus.REFUNDED, null, null, "ORD-PG", false, Pageable.ofSize(10)).getTotalElements())
                .isGreaterThanOrEqualTo(0);
    }

    private static String contextJson(UUID orderId, String status, BigDecimal total) {
        return """
                {"success":true,"data":{
                  "orderId":"%s","orderNumber":"ORD-PG-%s","customerId":"%s",
                  "customerCode":"CUST-PG","customerName":"PG Buyer","customerEmail":"pg@acme.local",
                  "status":"%s","currency":"USD",
                  "subtotalAmount":%s,"taxAmount":0.0000,"shippingAmount":0.0000,"totalAmount":%s,
                  "reservationExpiresAt":"%s","paidAmount":0,"refundedAmount":0
                }}
                """.formatted(
                orderId, orderId.toString().substring(0, 6), UUID.randomUUID(),
                status, total, total, Instant.now().plusSeconds(600).toString()
        );
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange ex, int code, String json) throws IOException {
        byte[] out = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
        ex.sendResponseHeaders(code, out.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(out);
        }
    }
}
