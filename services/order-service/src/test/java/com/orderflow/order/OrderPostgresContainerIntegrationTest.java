package com.orderflow.order;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.test.annotation.DirtiesContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.order.domain.Customer;
import com.orderflow.order.domain.OrderStatus;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.dto.OrderDtos.CreateOrderRequest;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderItemRequest;
import com.orderflow.order.repository.CustomerRepository;
import com.orderflow.order.repository.OrderIdempotencyKeyRepository;
import com.orderflow.order.repository.OrderOperationIntentRepository;
import com.orderflow.order.repository.OrderRepository;
import com.orderflow.order.service.OrderOrchestrationService;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class OrderPostgresContainerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_orders")
            .withUsername("orderflow_order_user")
            .withPassword("testcontainers_local");

    private static final UUID WH_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1");
    private static final UUID PROD_A = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb1");
    private static final UUID PROD_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2");
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final HttpServer MOCK_DOWNSTREAM;
    private static final Map<UUID, Integer> AVAILABLE_STOCK = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, Object>> RESERVATIONS_BY_KEY = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<String, Object>> RESERVATIONS_BY_ID = new ConcurrentHashMap<>();
    private static final AtomicBoolean SIMULATE_LOST_HTTP_RESPONSE_ONCE = new AtomicBoolean(false);
    private static final AtomicInteger HTTP_RESERVE_POST_COUNT = new AtomicInteger(0);

    static {
        try {
            MOCK_DOWNSTREAM = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            MOCK_DOWNSTREAM.createContext("/api/v1/auth/internal/service-token", ex -> {
                byte[] out = """
                        {"success":true,"data":{"tokenType":"Bearer","accessToken":"svc-test-jwt","expiresInSeconds":300,"scopes":["INVENTORY_ORCHESTRATION"]}}
                        """.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(out);
                }
            });

            MOCK_DOWNSTREAM.createContext("/api/v1/inventory/warehouses/", ex -> {
                String path = ex.getRequestURI().getPath();
                if (!path.endsWith(WH_ID.toString())) {
                    sendJson(ex, 404, "{\"success\":false,\"error\":{\"code\":\"RESOURCE_NOT_FOUND\",\"message\":\"Warehouse not found\"}}");
                    return;
                }
                sendJson(ex, 200, "{\"success\":true,\"data\":{\"id\":\"" + WH_ID + "\",\"code\":\"WH-PG-01\",\"name\":\"PG Hub\",\"status\":\"ACTIVE\"}}");
            });

            MOCK_DOWNSTREAM.createContext("/api/v1/inventory/products/", ex -> {
                String path = ex.getRequestURI().getPath();
                if (path.endsWith(PROD_A.toString())) {
                    sendJson(ex, 200, "{\"success\":true,\"data\":{\"id\":\"" + PROD_A + "\",\"sku\":\"SKU-PG-A\",\"name\":\"Switch A\",\"unitPrice\":100.00,\"currency\":\"USD\",\"active\":true}}");
                } else if (path.endsWith(PROD_B.toString())) {
                    sendJson(ex, 200, "{\"success\":true,\"data\":{\"id\":\"" + PROD_B + "\",\"sku\":\"SKU-PG-B\",\"name\":\"Router B\",\"unitPrice\":50.00,\"currency\":\"USD\",\"active\":true}}");
                } else {
                    sendJson(ex, 404, "{\"success\":false,\"error\":{\"code\":\"RESOURCE_NOT_FOUND\",\"message\":\"Product not found\"}}");
                }
            });

            MOCK_DOWNSTREAM.createContext("/api/v1/inventory/reservations", ex -> {
                String path = ex.getRequestURI().getPath();
                String method = ex.getRequestMethod();

                if ("GET".equals(method) && path.startsWith("/api/v1/inventory/reservations/by-key/")) {
                    String key = path.substring("/api/v1/inventory/reservations/by-key/".length());
                    Map<String, Object> existing = RESERVATIONS_BY_KEY.get(key);
                    if (existing == null) {
                        sendJson(ex, 404, "{\"success\":false,\"error\":{\"code\":\"RESOURCE_NOT_FOUND\",\"message\":\"Not found\"}}");
                    } else {
                        sendJson(ex, 200, JSON.writeValueAsString(Map.of("success", true, "data", existing)));
                    }
                    return;
                }

                if ("POST".equals(method) && path.endsWith("/release")) {
                    String idStr = path.substring("/api/v1/inventory/reservations/".length(), path.length() - "/release".length());
                    UUID resId = UUID.fromString(idStr);
                    Map<String, Object> res = RESERVATIONS_BY_ID.get(resId);
                    if (res == null) {
                        sendJson(ex, 404, "{\"success\":false,\"error\":{\"code\":\"RESOURCE_NOT_FOUND\",\"message\":\"Not found\"}}");
                        return;
                    }
                    if ("RESERVED".equals(res.get("status"))) {
                        res.put("status", "RELEASED");
                        UUID prodId = UUID.fromString((String) res.get("productId"));
                        int qty = ((Number) res.get("quantity")).intValue();
                        AVAILABLE_STOCK.computeIfPresent(prodId, (k, cur) -> cur + qty);
                    }
                    sendJson(ex, 200, JSON.writeValueAsString(Map.of("success", true, "data", res)));
                    return;
                }

                if ("POST".equals(method) && "/api/v1/inventory/reservations".equals(path)) {
                    HTTP_RESERVE_POST_COUNT.incrementAndGet();
                    JsonNode body = JSON.readTree(ex.getRequestBody());
                    UUID prodId = UUID.fromString(body.path("productId").asText());
                    UUID whId = UUID.fromString(body.path("warehouseId").asText());
                    int qty = body.path("quantity").asInt();
                    String key = body.path("idempotencyKey").asText();
                    String orderRef = body.path("orderReference").asText("ORD");

                    synchronized (MOCK_DOWNSTREAM) {
                        Map<String, Object> existing = RESERVATIONS_BY_KEY.get(key);
                        if (existing != null) {
                            sendJson(ex, 201, JSON.writeValueAsString(Map.of("success", true, "data", existing)));
                            return;
                        }
                        int avail = AVAILABLE_STOCK.getOrDefault(prodId, 0);
                        if (avail < qty) {
                            sendJson(ex, 409, "{\"success\":false,\"error\":{\"code\":\"INSUFFICIENT_STOCK\",\"message\":\"Insufficient stock: available=" + avail + ", requested=" + qty + "\"}}");
                            return;
                        }
                        AVAILABLE_STOCK.put(prodId, avail - qty);
                        UUID resId = UUID.randomUUID();
                        Map<String, Object> created = new ConcurrentHashMap<>();
                        created.put("id", resId.toString());
                        created.put("idempotencyKey", key);
                        created.put("orderReference", orderRef);
                        created.put("productId", prodId.toString());
                        created.put("warehouseId", whId.toString());
                        created.put("quantity", qty);
                        created.put("status", "RESERVED");
                        created.put("expiresAt", Instant.now().plusSeconds(900).toString());
                        RESERVATIONS_BY_KEY.put(key, created);
                        RESERVATIONS_BY_ID.put(resId, created);

                        // Simulate lost HTTP response after remote commit!
                        if (SIMULATE_LOST_HTTP_RESPONSE_ONCE.compareAndSet(true, false)) {
                            sendJson(ex, 503, "{\"success\":false,\"error\":{\"code\":\"DOWNSTREAM_UNAVAILABLE\",\"message\":\"Simulated dropped response after commit\"}}");
                            return;
                        }
                        sendJson(ex, 201, JSON.writeValueAsString(Map.of("success", true, "data", created)));
                    }
                    return;
                }

                sendJson(ex, 404, "{\"success\":false,\"error\":{\"code\":\"RESOURCE_NOT_FOUND\",\"message\":\"Unhandled route\"}}");
            });
            MOCK_DOWNSTREAM.start();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @AfterAll
    static void stopMockDownstream() {
        MOCK_DOWNSTREAM.stop(0);
    }

    @DynamicPropertySource
    static void postgresAndHttpProperties(DynamicPropertyRegistry registry) {
        String baseUrl = "http://localhost:" + MOCK_DOWNSTREAM.getAddress().getPort();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("orderflow.order.inventory.base-url", () -> baseUrl);
        registry.add("orderflow.order.service-auth.auth-base-url", () -> baseUrl);
        registry.add("orderflow.order.service-auth.client-secret", () -> "tc-secret-123");
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderIdempotencyKeyRepository idempotencyKeyRepository;
    @Autowired private OrderOperationIntentRepository intentRepository;
    @Autowired private OrderOrchestrationService orchestrationService;

    @BeforeEach
    void resetState() {
        AVAILABLE_STOCK.clear();
        RESERVATIONS_BY_KEY.clear();
        RESERVATIONS_BY_ID.clear();
        HTTP_RESERVE_POST_COUNT.set(0);
        SIMULATE_LOST_HTTP_RESPONSE_ONCE.set(false);
    }

    @Test
    void flywayConcurrencyLostHttpResponseCompensationAndSearchHoldOnPostgres16() throws Exception {
        Integer migrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertThat(migrations).isEqualTo(5);

        Customer customer = customerRepository.saveAndFlush(new Customer(
                "CUST-PG-01", "PostgreSQL Verified Buyer", "pg.buyer@acme.local",
                null, "PG Enterprises", "100 Container Way", null, true
        ));

        AVAILABLE_STOCK.put(PROD_A, 100);
        AVAILABLE_STOCK.put(PROD_B, 10);

        // 1. Concurrent duplicate order requests (10 parallel threads sharing one idempotencyKey)
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ActorContext actor = new ActorContext("actor-pg", "ops@orderflow.local");
        try {
            List<Future<UUID>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return orchestrationService.createOrder(new CreateOrderRequest(
                            customer.getId(), WH_ID, "pg-concurrent-order-1", "Concurrent duplicate test",
                            List.of(new OrderItemRequest(PROD_A, null, 10))
                    ), actor).id();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            UUID canonicalOrderId = futures.get(0).get(15, TimeUnit.SECONDS);
            for (Future<UUID> f : futures) {
                assertThat(f.get(15, TimeUnit.SECONDS)).isEqualTo(canonicalOrderId);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(idempotencyKeyRepository.count()).isEqualTo(1);
        assertThat(AVAILABLE_STOCK.get(PROD_A)).isEqualTo(90);

        // PostgreSQL CHECK constraint blocks monetary invariant violation at SQL level
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE orders SET total_amount = total_amount + 1.00"))
                .isInstanceOf(Exception.class);

        // 2. Real HttpInventoryClient lost-response recovery over TCP HTTP:
        // Inventory commits reserve for PROD_A, drops/503s HTTP response; HttpInventoryClient probes /by-key and recovers!
        SIMULATE_LOST_HTTP_RESPONSE_ONCE.set(true);
        OrderDetailResponse lostResRecovered = orchestrationService.createOrder(new CreateOrderRequest(
                customer.getId(), WH_ID, "pg-lost-http-order", null,
                List.of(new OrderItemRequest(PROD_A, null, 15))
        ), actor);
        assertThat(lostResRecovered.status()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(AVAILABLE_STOCK.get(PROD_A)).isEqualTo(75); // Exactly 15 deducted, NO double deduction!

        // 3. Partial failure on multi-item order over real HTTP compensates PROD_A completely
        OrderDetailResponse partialFail = orchestrationService.createOrder(new CreateOrderRequest(
                customer.getId(), WH_ID, "pg-partial-fail-order", null,
                List.of(new OrderItemRequest(PROD_A, null, 20), new OrderItemRequest(PROD_B, null, 999))
        ), actor);
        assertThat(partialFail.status()).isEqualTo(OrderStatus.INVENTORY_FAILED);
        assertThat(AVAILABLE_STOCK.get(PROD_A)).isEqualTo(75); // Released cleanly!
        assertThat(intentRepository.countByStatusIn(List.of(com.orderflow.order.domain.OperationIntentStatus.COMPENSATED)))
                .isGreaterThanOrEqualTo(1);

        // 4. PostgreSQL Criteria queries handle nullable & populated filters safely
        var page = Pageable.ofSize(10);
        assertThat(customerRepository.search(null, null, page).getTotalElements()).isEqualTo(1);
        assertThat(customerRepository.search("%pg%", true, page).getTotalElements()).isEqualTo(1);
        assertThat(orderRepository.search(null, null, null, null, false, page).getTotalElements()).isEqualTo(3);
        assertThat(orderRepository.search(OrderStatus.INVENTORY_FAILED, customer.getId(), WH_ID, "%ord-%", true, page).getTotalElements())
                .isEqualTo(1);
    }
}
