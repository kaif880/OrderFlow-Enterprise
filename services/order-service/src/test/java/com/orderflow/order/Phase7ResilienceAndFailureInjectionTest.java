package com.orderflow.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.annotation.DirtiesContext;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryLineResult;
import com.orderflow.common.contract.events.SagaEventPayloads.InventoryReplyPayload;
import com.orderflow.common.messaging.InboxEventRepository;
import com.orderflow.common.messaging.InboxMessageProcessor;
import com.orderflow.common.messaging.InboxStatus;
import com.orderflow.common.messaging.OutboxEventEntity;
import com.orderflow.common.messaging.OutboxEventRecorder;
import com.orderflow.common.messaging.OutboxEventRepository;
import com.orderflow.common.messaging.OutboxPublisherService;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.common.resilience.DistributedJobLock;
import com.orderflow.order.client.InventoryClient;
import com.orderflow.order.client.InventoryClientException;
import com.orderflow.order.domain.Customer;
import com.orderflow.order.domain.Incident;
import com.orderflow.order.domain.IncidentAction;
import com.orderflow.order.domain.IncidentFailureCategory;
import com.orderflow.order.domain.IncidentRecoveryActionType;
import com.orderflow.order.domain.IncidentSeverity;
import com.orderflow.order.domain.IncidentStatus;
import com.orderflow.order.domain.OrderStatus;
import com.orderflow.order.domain.SagaCompensation;
import com.orderflow.order.domain.SagaCompensationStatus;
import com.orderflow.order.domain.SagaCompensationType;
import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.domain.SagaInstance;
import com.orderflow.order.domain.SagaType;
import com.orderflow.order.dto.IncidentDtos.IncidentDetailResponse;
import com.orderflow.order.dto.IncidentDtos.IncidentItem;
import com.orderflow.order.dto.IncidentDtos.IncidentRecoverRequest;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.dto.OrderDtos.CreateOrderRequest;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderItemRequest;
import com.orderflow.order.dto.OrderDtos.PaymentLockRequest;
import com.orderflow.order.repository.CustomerRepository;
import com.orderflow.order.repository.IncidentActionRepository;
import com.orderflow.order.repository.IncidentRepository;
import com.orderflow.order.repository.OrderRepository;
import com.orderflow.order.repository.SagaCompensationRepository;
import com.orderflow.order.repository.SagaInstanceRepository;
import com.orderflow.order.service.IncidentManagementService;
import com.orderflow.order.service.OrderOrchestrationService;
import com.orderflow.order.service.OrderSagaCoordinator;
import com.rabbitmq.client.Channel;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class Phase7ResilienceAndFailureInjectionTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_orders")
            .withUsername("orderflow_order_user")
            .withPassword("testcontainers_local");

    @Container
    static final RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:3.13.7-management-alpine");

    private static final KeyPair RSA_KEYS = generateKeys();
    private static final HttpServer MOCK_INVENTORY_AND_AUTH;
    private static final AtomicInteger INVENTORY_HTTP_STATUS = new AtomicInteger(200);
    private static final AtomicInteger INVENTORY_RESERVE_CALLS = new AtomicInteger(0);
    private static final UUID WH_ID = UUID.fromString("11111111-aaaa-4aaa-8aaa-aaaaaaaaaaa1");
    private static final UUID PROD_ID = UUID.fromString("22222222-bbbb-4bbb-8bbb-bbbbbbbbbbb2");

    static {
        try {
            MOCK_INVENTORY_AND_AUTH = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            MOCK_INVENTORY_AND_AUTH.createContext("/api/v1/auth/internal/service-token", ex -> {
                byte[] out = """
                        {"success":true,"data":{"tokenType":"Bearer","accessToken":"svc-jwt","expiresInSeconds":300,"scopes":["INVENTORY_ORCHESTRATION"]}}
                        """.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(out);
                }
            });
            MOCK_INVENTORY_AND_AUTH.createContext("/api/v1/inventory/warehouses/", ex -> {
                byte[] out = String.format("""
                        {"success":true,"data":{"id":"%s","code":"WH-P7","name":"Phase 7 Hub","status":"ACTIVE"}}
                        """, WH_ID).getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(out);
                }
            });
            MOCK_INVENTORY_AND_AUTH.createContext("/api/v1/inventory/products/", ex -> {
                byte[] out = String.format("""
                        {"success":true,"data":{"id":"%s","sku":"SKU-P7","name":"Resilience Switch","unitPrice":49.5000,"currency":"USD","active":true}}
                        """, PROD_ID).getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(out);
                }
            });
            MOCK_INVENTORY_AND_AUTH.createContext("/api/v1/inventory/reservations", ex -> {
                INVENTORY_RESERVE_CALLS.incrementAndGet();
                int st = INVENTORY_HTTP_STATUS.get();
                byte[] out;
                if (st == 200) {
                    out = String.format("""
                            {"success":true,"data":{"id":"%s","idempotencyKey":"k","orderReference":"o","productId":"%s","warehouseId":"%s","quantity":1,"status":"RESERVED","expiresAt":"%s"}}
                            """, UUID.randomUUID(), PROD_ID, WH_ID, Instant.now().plusSeconds(600))
                            .getBytes(StandardCharsets.UTF_8);
                } else if (st == 409) {
                    out = """
                            {"success":false,"error":{"code":"INSUFFICIENT_STOCK","message":"Insufficient available stock"}}
                            """.getBytes(StandardCharsets.UTF_8);
                } else {
                    out = """
                            {"success":false,"error":{"code":"DOWNSTREAM_UNAVAILABLE","message":"Simulated 503 outage"}}
                            """.getBytes(StandardCharsets.UTF_8);
                }
                ex.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
                ex.sendResponseHeaders(st, out.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(out);
                }
            });
            MOCK_INVENTORY_AND_AUTH.start();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @AfterAll
    static void tearDown() {
        MOCK_INVENTORY_AND_AUTH.stop(0);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        String baseUrl = "http://localhost:" + MOCK_INVENTORY_AND_AUTH.getAddress().getPort();
        String pubPem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(RSA_KEYS.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        registry.add("orderflow.security.jwt.public-key-pem", () -> pubPem);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.autoconfigure.exclude", () ->
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration");
        registry.add("spring.rabbitmq.host", RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port", RABBITMQ::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBITMQ::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBITMQ::getAdminPassword);
        registry.add("spring.rabbitmq.connection-timeout", () -> "1000");
        registry.add("spring.rabbitmq.publisher-confirm-type", () -> "correlated");
        registry.add("spring.rabbitmq.publisher-returns", () -> "true");
        registry.add("spring.rabbitmq.template.mandatory", () -> "true");
        registry.add("orderflow.messaging.enabled", () -> "true");
        registry.add("orderflow.messaging.publisher-enabled", () -> "true");
        registry.add("orderflow.messaging.service-name", () -> "order-service");
        registry.add("orderflow.messaging.outbox-poll-interval-ms", () -> "600000");
        registry.add("orderflow.messaging.publish-confirm-timeout-ms", () -> "1200");
        registry.add("orderflow.messaging.outbox-retry-backoff-seconds", () -> "1");
        registry.add("orderflow.order.async-saga-enabled", () -> "true");
        registry.add("orderflow.order.reconciliation-enabled", () -> "false");
        registry.add("orderflow.order.reconciliation-interval-ms", () -> "600000");
        registry.add("orderflow.order.stuck-saga-threshold-seconds", () -> "15");
        registry.add("orderflow.order.inventory.base-url", () -> baseUrl);
        registry.add("orderflow.order.inventory.sync-max-attempts", () -> "2");
        registry.add("orderflow.order.inventory.sync-retry-delay-ms", () -> "20");
        registry.add("orderflow.order.service-auth.auth-base-url", () -> baseUrl);
        registry.add("orderflow.order.service-auth.client-secret", () -> "test-secret");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private InventoryClient inventoryClient;
    @Autowired private CircuitBreakerRegistry cbRegistry;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderOrchestrationService orchestrationService;
    @Autowired private OrderSagaCoordinator sagaCoordinator;
    @Autowired private SagaInstanceRepository sagaRepository;
    @Autowired private SagaCompensationRepository compensationRepository;
    @Autowired private OutboxEventRecorder outboxRecorder;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private OutboxPublisherService outboxPublisherService;
    @Autowired private IncidentManagementService incidentService;
    @Autowired private IncidentRepository incidentRepository;
    @Autowired private IncidentActionRepository actionRepository;
    @Autowired private TransactionTemplate txTemplate;
    @Autowired private ObjectMapper objectMapper;

    private Customer customer;

    @BeforeEach
    void setupCleanState() {
        INVENTORY_HTTP_STATUS.set(200);
        INVENTORY_RESERVE_CALLS.set(0);
        cbRegistry.circuitBreaker("inventory-service").reset();
        jdbcTemplate.execute("DELETE FROM incident_actions");
        jdbcTemplate.execute("DELETE FROM incidents");
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM inbox_events");
        jdbcTemplate.execute("DELETE FROM saga_compensations");
        jdbcTemplate.execute("DELETE FROM saga_history");
        jdbcTemplate.execute("DELETE FROM saga_steps");
        jdbcTemplate.execute("DELETE FROM saga_instances");
        jdbcTemplate.execute("DELETE FROM order_operation_intents");
        jdbcTemplate.execute("DELETE FROM order_idempotency_keys");
        jdbcTemplate.execute("DELETE FROM order_status_history");
        jdbcTemplate.execute("DELETE FROM order_items");
        jdbcTemplate.execute("DELETE FROM orders");
        jdbcTemplate.execute("DELETE FROM customers");
        customer = customerRepository.saveAndFlush(new Customer(
                "CUST-P7-" + UUID.randomUUID().toString().substring(0, 6),
                "Phase 7 Resilience Buyer", "p7@orderflow.local", "OrderFlow QA",
                "77 Reliability Way", null, null, true
        ));
    }

    @Test
    @Order(1)
    void inventoryCircuitBreakerOpensOn503FailsFastEmitsIncidentAndIgnores4xx() {
        // 4xx Insufficient stock does NOT trip CircuitBreaker (minimumNumberOfCalls=5 in defaults)
        INVENTORY_HTTP_STATUS.set(409);
        for (int i = 0; i < 6; i++) {
            final int idx = i;
            assertThatThrownBy(() -> inventoryClient.reserveStock(PROD_ID, WH_ID, 1, "4xx-" + idx, "ORD-4XX", 15))
                    .isInstanceOf(InventoryClientException.class)
                    .satisfies(ex -> assertThat(((InventoryClientException) ex).getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_STOCK));
        }
        CircuitBreaker cb = cbRegistry.circuitBreaker("inventory-service");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Now simulate 503 downstream outage: sync-max-attempts=2 per reserveStock -> 3 reserve calls generate 5+ failures -> OPEN
        INVENTORY_HTTP_STATUS.set(503);
        INVENTORY_RESERVE_CALLS.set(0);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            assertThatThrownBy(() -> inventoryClient.reserveStock(PROD_ID, WH_ID, 1, "503-" + idx, "ORD-503", 15))
                    .isInstanceOf(InventoryClientException.class);
        }
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int recordedCallsBeforeOpenRejection = INVENTORY_RESERVE_CALLS.get();

        // Next call while OPEN must fail fast IMMEDIATELY (isCircuitBreakerOpen = true, 0 HTTP calls)
        assertThatThrownBy(() -> inventoryClient.reserveStock(PROD_ID, WH_ID, 1, "503-fast", "ORD-FAST", 15))
                .isInstanceOf(InventoryClientException.class)
                .satisfies(ex -> {
                    InventoryClientException ice = (InventoryClientException) ex;
                    assertThat(ice.isCircuitBreakerOpen()).isTrue();
                    assertThat(ice.getHttpStatus()).isEqualTo(503);
                });
        assertThat(INVENTORY_RESERVE_CALLS.get()).isEqualTo(recordedCallsBeforeOpenRejection);

        // Incident registry automatically recorded the CIRCUIT_BREAKER_OPEN incident
        List<Incident> cbIncidents = incidentRepository.findAll().stream()
                .filter(inc -> inc.getFailureCategory() == IncidentFailureCategory.CIRCUIT_BREAKER_OPEN)
                .toList();
        assertThat(cbIncidents).hasSize(1);
        assertThat(cbIncidents.get(0).getStatus()).isEqualTo(IncidentStatus.OPEN);
    }

    @Test
    @Order(2)
    void stuckSagaAndExhaustedCompensationEscalateToManualInterventionWithDeduplicatedIncidentsAndGuardedRecovery() throws Exception {
        ActorContext opsActor = new ActorContext("ops-1", "ops@orderflow.local");
        OrderDetailResponse created = orchestrationService.createOrder(new CreateOrderRequest(
                customer.getId(), WH_ID, "p7-stuck-1", "Stuck Saga test",
                List.of(new OrderItemRequest(PROD_ID, WH_ID, 1))
        ), opsActor);

        SagaInstance saga = sagaRepository.findTopByOrderIdOrderByStartedAtDesc(created.id()).orElseThrow();
        // Force updatedAt back in time > stuckSagaThresholdSeconds (15s) directly in PostgreSQL
        jdbcTemplate.update("UPDATE saga_instances SET updated_at = NOW() - INTERVAL '120 seconds' WHERE id = ?", saga.getId());

        int escalated = sagaCoordinator.detectAndEscalateStuckSagas();
        assertThat(escalated).isEqualTo(1);
        SagaInstance updatedSaga = sagaRepository.findById(saga.getId()).orElseThrow();
        assertThat(updatedSaga.getStatus()).isEqualTo(SagaExecutionStatus.MANUAL_INTERVENTION_REQUIRED);

        // Create exhausted compensation -> CRITICAL COMPENSATION_EXHAUSTED incident + retry test
        SagaCompensation comp = compensationRepository.saveAndFlush(SagaCompensation.create(
                saga.getId(), "RELEASE_STOCK", SagaCompensationType.RELEASE_INVENTORY,
                "inventory-service", "comp-exhaust-" + UUID.randomUUID(), 2
        ));
        jdbcTemplate.update("UPDATE saga_compensations SET status = 'FAILED_RETRYABLE', attempt_count = 2, next_retry_at = NOW() - INTERVAL '5 seconds' WHERE id = ?", comp.getId());

        sagaCoordinator.retryDueCompensations();
        SagaCompensation exhausted = compensationRepository.findById(comp.getId()).orElseThrow();
        assertThat(exhausted.getStatus()).isEqualTo(SagaCompensationStatus.FAILED_TERMINAL);

        List<Incident> incidents = incidentRepository.findAll();
        Incident compIncident = incidents.stream()
                .filter(i -> i.getFailureCategory() == IncidentFailureCategory.COMPENSATION_EXHAUSTED)
                .findFirst().orElseThrow();
        assertThat(compIncident.getSeverity()).isEqualTo(IncidentSeverity.CRITICAL);

        // RBAC Verification via MockMvc
        String viewerJwt = signToken(List.of("VIEWER"));
        String financeJwt = signToken(List.of("FINANCE_MANAGER"));
        String inventoryJwt = signToken(List.of("INVENTORY_MANAGER"));
        String opsJwt = signToken(List.of("OPERATIONS_MANAGER"));

        mockMvc.perform(get("/api/v1/incidents")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/incidents")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt))
                .andExpect(status().isForbidden());
        // INVENTORY_MANAGER can read & acknowledge but cannot trigger recovery
        mockMvc.perform(get("/api/v1/incidents")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(2));
        mockMvc.perform(post("/api/v1/incidents/" + compIncident.getId() + "/recover")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new IncidentRecoverRequest(
                                IncidentRecoveryActionType.RETRY_COMPENSATION, comp.getId(), "Unauthorized attempt"))))
                .andExpect(status().isForbidden());

        // OPERATIONS_MANAGER executes guarded compensation retry -> SUCCEEDED + audit timeline
        mockMvc.perform(post("/api/v1/incidents/" + compIncident.getId() + "/recover")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new IncidentRecoverRequest(
                                IncidentRecoveryActionType.RETRY_COMPENSATION, comp.getId(), "Operator manual compensation retry"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISPATCHED"));

        // Mark Saga COMPENSATED and verify guarded recovery rejects terminal replay with 409 CONFLICT + REJECTED audit row
        jdbcTemplate.update("UPDATE saga_instances SET status = 'COMPENSATED' WHERE id = ?", saga.getId());
        mockMvc.perform(post("/api/v1/incidents/" + compIncident.getId() + "/recover")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new IncidentRecoverRequest(
                                IncidentRecoveryActionType.RETRY_COMPENSATION, comp.getId(), "Invalid terminal retry"))))
                .andExpect(status().isConflict());

        IncidentDetailResponse detail = incidentService.getDetail(compIncident.getId());
        assertThat(detail.actions().stream().anyMatch(a -> "REJECTED".equals(a.outcome()))).isTrue();
    }

    @Test
    @Order(3)
    void concurrentIncidentDeduplicationAndRedisOutageFallbackAndPaymentCancelRace() throws Exception {
        // 1. Concurrent incident deduplication (10 parallel threads reporting same failure -> 1 OPEN row, occurrenceCount == 10)
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch barrier = new CountDownLatch(1);
        List<Future<IncidentItem>> incFutures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            incFutures.add(pool.submit(() -> {
                barrier.await();
                return incidentService.reportOrDeduplicate(
                        IncidentFailureCategory.DOWNSTREAM_TIMEOUT, IncidentSeverity.HIGH, "inventory-service",
                        "RACE_DEDUP_KEY_1", "Timeout burst", "Simulated concurrent timeouts",
                        "corr-" + idx, null, null, null, null, null, idx, "Timeout #" + idx
                );
            }));
        }
        barrier.countDown();
        for (Future<IncidentItem> f : incFutures) {
            f.get(10, TimeUnit.SECONDS);
        }
        List<Incident> dedupRows = incidentRepository.findAll().stream()
                .filter(i -> "RACE_DEDUP_KEY_1".equals(i.getDedupKey())).toList();
        assertThat(dedupRows).hasSize(1);
        assertThat(dedupRows.get(0).getOccurrenceCount()).isEqualTo(threads);

        // 2. Redis lock outage graceful fallback
        StringRedisTemplate failingRedis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(failingRedis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("Simulated Redis outage"));
        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(failingRedis);
        DistributedJobLock lock = new DistributedJobLock(provider);
        AtomicInteger fallbackRan = new AtomicInteger(0);
        boolean completed = lock.executeWithOptionalLock("test-reconcile", Duration.ofSeconds(10), fallbackRan::incrementAndGet);
        assertThat(completed).isTrue();
        assertThat(fallbackRan.get()).isEqualTo(1);

        // 3. Payment lock vs Order cancellation concurrency race under pessimistic Order lock
        ActorContext actor = new ActorContext("race-user", "race@orderflow.local");
        OrderDetailResponse ord = orchestrationService.createOrder(new CreateOrderRequest(
                customer.getId(), WH_ID, "p7-race-ord-1", "Payment vs cancel race",
                List.of(new OrderItemRequest(PROD_ID, WH_ID, 1))
        ), actor);
        SagaInstance saga = sagaRepository.findTopByOrderIdOrderByStartedAtDesc(ord.id()).orElseThrow();
        UUID orderItemId = ord.items().get(0).id();

        // Advance order cleanly to AWAITING_PAYMENT
        sagaCoordinator.handleInventoryReservationCompleted(OrderFlowEventEnvelope.of(
                EventTypes.INVENTORY_RESERVATION_COMPLETED, "corr-race", null, saga.getId(), ord.id().toString(), "inventory-service",
                new InventoryReplyPayload(
                        saga.getId(), ord.id(), ord.orderNumber(), null, "RESERVED", false, null,
                        List.of(new InventoryLineResult(
                                orderItemId, UUID.randomUUID(), ord.items().get(0).reservationIdempotencyKey(),
                                "RESERVED", Instant.now().plusSeconds(600), null
                        ))
                )
        ));
        jdbcTemplate.update("UPDATE orders SET status = 'AWAITING_PAYMENT' WHERE id = ?", ord.id());

        CountDownLatch raceLatch = new CountDownLatch(1);
        Future<Boolean> cancelFuture = pool.submit(() -> {
            raceLatch.await();
            try {
                sagaCoordinator.initiateCancelReleaseSaga(ord.id(), "Concurrent cancel", actor, "corr-race");
                return true;
            } catch (BusinessException ex) {
                return false;
            }
        });
        Future<Boolean> payLockFuture = pool.submit(() -> {
            raceLatch.await();
            try {
                orchestrationService.lockOrderForPayment(ord.id(), new PaymentLockRequest(
                        UUID.randomUUID(), "PENDING", actor.userId(), actor.email()), actor);
                return true;
            } catch (BusinessException ex) {
                return false;
            }
        });
        raceLatch.countDown();
        boolean cancelWon = cancelFuture.get(10, TimeUnit.SECONDS);
        boolean payWon = payLockFuture.get(10, TimeUnit.SECONDS);
        pool.shutdownNow();

        // Strictly mutually exclusive: exactly one wins, never both!
        assertThat(cancelWon ^ payWon).isTrue();
        com.orderflow.order.domain.Order finalOrder = orderRepository.findById(ord.id()).orElseThrow();
        assertThat(finalOrder.getStatus()).isIn(OrderStatus.CANCELLATION_PENDING, OrderStatus.PAYMENT_PENDING);
    }

    @Test
    @Order(4)
    void rabbitMqBrokerOutageRecordsDeduplicatedOutboxIncidentAndRecoversCleanlyOnResume() throws Exception {
        OutboxEventEntity recorded = txTemplate.execute(status -> {
            var env = outboxRecorder.newEnvelope(
                    EventTypes.NOTIFICATION_ORDER_LIFECYCLE, "corr-broker-outage", null,
                    UUID.randomUUID(), customer.getId().toString(),
                    Map.of("orderNumber", "ORD-OUTAGE-1", "message", "Outage recovery check")
            );
            return outboxRecorder.record(MessagingTopology.EXCHANGE_EVENTS, MessagingTopology.RK_NOTIF_ORDER_EVENT, "ORDER", env);
        });
        assertThat(recorded).isNotNull();

        try {
            RABBITMQ.getDockerClient().pauseContainerCmd(RABBITMQ.getContainerId()).exec();

            // Attempt 1 & Attempt 2 while broker paused -> BROKER_OUTAGE incident created & deduplicated cleanly
            outboxPublisherService.publishDueEvents();
            jdbcTemplate.update("UPDATE outbox_events SET next_retry_at = NULL WHERE id = ?", recorded.getId());
            outboxPublisherService.publishDueEvents();

            OutboxEventEntity failed = outboxRepository.findById(recorded.getId()).orElseThrow();
            assertThat(failed.getStatus()).isEqualTo(OutboxStatus.FAILED_RETRYABLE);
            assertThat(failed.getAttemptCount()).isEqualTo(2);

            List<Incident> brokerIncidents = incidentRepository.findAll().stream()
                    .filter(i -> i.getFailureCategory() == IncidentFailureCategory.BROKER_OUTAGE)
                    .toList();
            assertThat(brokerIncidents).hasSize(1);
        } finally {
            try {
                RABBITMQ.getDockerClient().unpauseContainerCmd(RABBITMQ.getContainerId()).exec();
            } catch (Exception ignored) {
            }
        }

        // After RabbitMQ recovers, clear retry cooldown (simulating operator replay or timer expiry) and publish!
        Incident brokerIncident = incidentRepository.findAll().stream()
                .filter(i -> i.getFailureCategory() == IncidentFailureCategory.BROKER_OUTAGE)
                .findFirst().orElseThrow();
        incidentService.executeRecovery(
                brokerIncident.getId(),
                new IncidentRecoverRequest(IncidentRecoveryActionType.REPLAY_OUTBOX, recorded.getId(), "Broker recovered; replay queued event"),
                new ActorContext("ops-1", "ops@orderflow.local"),
                "corr-recover"
        );
        outboxPublisherService.publishDueEvents();

        OutboxEventEntity published = outboxRepository.findById(recorded.getId()).orElseThrow();
        assertThat(published.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
    }

    @Test
    @Order(5)
    void inboxReusesCommittedResultAfterAckLossAndPersistsRetryExhaustion(
            @Autowired InboxMessageProcessor processor, @Autowired InboxEventRepository repository
    ) throws Exception {
        var successful = OrderFlowEventEnvelope.of("test.inbox", "corr-ack-loss", null, null,
                customer.getId().toString(), "test", Map.of("message", "Committed handler"));
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(7L);
        Message message = new Message(objectMapper.writeValueAsBytes(successful), properties);
        Channel disconnected = mock(Channel.class);
        org.mockito.Mockito.doThrow(new IOException("Channel disconnected after database commit"))
                .when(disconnected).basicAck(7L, false);
        AtomicInteger effects = new AtomicInteger();
        assertThatThrownBy(() -> processor.process(message, disconnected, "ack-loss-test", Map.class,
                envelope -> effects.incrementAndGet())).isInstanceOf(IOException.class);

        Channel reconnected = mock(Channel.class);
        processor.process(message, reconnected, "ack-loss-test", Map.class, envelope -> effects.incrementAndGet());
        org.mockito.Mockito.verify(reconnected).basicAck(7L, false);
        assertThat(effects.get()).isEqualTo(1);
        assertThat(repository.findByEventId(successful.eventId()).orElseThrow().getStatus()).isEqualTo(InboxStatus.PROCESSED);

        var failing = OrderFlowEventEnvelope.of("test.inbox", "corr-retry-exhaustion", null, null,
                customer.getId().toString(), "test", Map.of("message", "Failing handler"));
        Message failure = new Message(objectMapper.writeValueAsBytes(failing), properties);
        Channel failingChannel = mock(Channel.class);
        for (int attempt = 0; attempt < 4; attempt++) {
            processor.process(failure, failingChannel, "retry-exhaustion-test", Map.class, envelope -> {
                throw new IllegalStateException("Injected handler failure");
            });
        }
        org.mockito.Mockito.verify(failingChannel, org.mockito.Mockito.times(3)).basicNack(7L, false, true);
        org.mockito.Mockito.verify(failingChannel).basicNack(7L, false, false);
        var failedRow = repository.findByEventId(failing.eventId()).orElseThrow();
        assertThat(failedRow.getAttemptCount()).isEqualTo(4);
        assertThat(failedRow.getStatus()).isEqualTo(InboxStatus.DEAD_LETTERED);
    }

    @Test
    @Order(6)
    void concurrentRecoverySweepDispatchesOneDueCompensationWhenRedisIsUnavailable() throws Exception {
        ActorContext actor = new ActorContext("sweep-test", "ops@orderflow.local");
        OrderDetailResponse created = orchestrationService.createOrder(new CreateOrderRequest(
                customer.getId(), WH_ID, "p7-overlapping-sweep", "Overlapping sweep",
                List.of(new OrderItemRequest(PROD_ID, WH_ID, 1))
        ), actor);
        SagaInstance saga = sagaRepository.findTopByOrderIdOrderByStartedAtDesc(created.id()).orElseThrow();
        SagaCompensation comp = compensationRepository.saveAndFlush(SagaCompensation.create(
                saga.getId(), "RELEASE_STOCK", SagaCompensationType.RELEASE_INVENTORY,
                "inventory-service", "p7-comp-" + saga.getId(), 3));
        jdbcTemplate.update("UPDATE saga_compensations SET next_retry_at = NOW() - INTERVAL '1 second' WHERE id = ?", comp.getId());

        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Void> sweep = () -> {
                start.await();
                sagaCoordinator.retryDueCompensations();
                return null;
            };
            Future<Void> first = workers.submit(sweep);
            Future<Void> second = workers.submit(sweep);
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(compensationRepository.findById(comp.getId()).orElseThrow().getAttemptCount()).isEqualTo(2);
        assertThat(outboxRepository.findBySagaIdOrderByCreatedAtAsc(saga.getId()))
                .filteredOn(row -> EventTypes.ORDER_RELEASE_INVENTORY_REQUESTED.equals(row.getEventType())).hasSize(1);
    }

    private static KeyPair generateKeys() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String signToken(List<String> roles) throws Exception {
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .jwtID(UUID.randomUUID().toString())
                .issuer("https://auth.orderflow.local")
                .audience("orderflow-api")
                .subject(UUID.randomUUID().toString())
                .issueTime(Date.from(Instant.now().minusSeconds(5)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim(SecurityConstants.CLAIM_EMAIL, "qa@orderflow.local")
                .claim(SecurityConstants.CLAIM_ROLES, roles)
                .claim(SecurityConstants.CLAIM_SESSION_ID, UUID.randomUUID().toString())
                .build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner((RSAPrivateKey) RSA_KEYS.getPrivate()));
        return jwt.serialize();
    }
}
