package com.orderflow.order;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.order.client.InventoryClient;
import com.orderflow.order.client.InventoryClient.InventoryReservationSnapshot;
import com.orderflow.order.client.InventoryClient.ProductSnapshot;
import com.orderflow.order.client.InventoryClient.WarehouseSnapshot;
import com.orderflow.order.client.InventoryClientException;
import com.orderflow.order.client.InventoryClientException.FailureCategory;
import com.orderflow.order.domain.OperationIntentStatus;
import com.orderflow.order.domain.OperationIntentType;
import com.orderflow.order.domain.Order;
import com.orderflow.order.domain.OrderItem;
import com.orderflow.order.domain.OrderOperationIntent;
import com.orderflow.order.domain.OrderStatus;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.dto.OrderDtos.CreateOrderRequest;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderItemRequest;
import com.orderflow.order.repository.CustomerRepository;
import com.orderflow.order.repository.OrderIdempotencyKeyRepository;
import com.orderflow.order.repository.OrderItemRepository;
import com.orderflow.order.repository.OrderOperationIntentRepository;
import com.orderflow.order.repository.OrderRepository;
import com.orderflow.order.repository.OrderStatusHistoryRepository;
import com.orderflow.order.service.OrderOrchestrationService;
import com.orderflow.order.service.OrderStateStore;
import com.orderflow.order.service.OrderStateStore.ValidatedOrderLineSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrderOrchestrationIntegrationTest {

    private static final KeyPair RSA_KEY_PAIR = generateKeyPair();

    @DynamicPropertySource
    static void jwtProps(DynamicPropertyRegistry registry) {
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(RSA_KEY_PAIR.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        registry.add("orderflow.security.jwt.public-key-pem", () -> pem);
        registry.add("orderflow.order.tax-rate", () -> "0.10");
        registry.add("orderflow.order.shipping-fee", () -> "12.50");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemRepository itemRepository;
    @Autowired private OrderStatusHistoryRepository historyRepository;
    @Autowired private OrderIdempotencyKeyRepository idempotencyKeyRepository;
    @Autowired private OrderOperationIntentRepository intentRepository;
    @Autowired private OrderOrchestrationService orchestrationService;
    @Autowired private OrderStateStore stateStore;

    @MockitoBean
    private InventoryClient inventoryClient;

    private String adminJwt;
    private String opsManagerJwt;
    private String inventoryManagerJwt;
    private String financeManagerJwt;
    private String viewerJwt;

    private UUID whEastId;
    private UUID whWestId;
    private UUID prodAId;
    private UUID prodBId;

    @BeforeEach
    void setUp() throws Exception {
        intentRepository.deleteAll();
        idempotencyKeyRepository.deleteAll();
        historyRepository.deleteAll();
        itemRepository.deleteAll();
        orderRepository.deleteAll();
        customerRepository.deleteAll();
        reset(inventoryClient);

        adminJwt = signToken("admin@orderflow.local", List.of("ADMIN"));
        opsManagerJwt = signToken("ops@orderflow.local", List.of("OPERATIONS_MANAGER"));
        inventoryManagerJwt = signToken("inv@orderflow.local", List.of("INVENTORY_MANAGER"));
        financeManagerJwt = signToken("fin@orderflow.local", List.of("FINANCE_MANAGER"));
        viewerJwt = signToken("viewer@orderflow.local", List.of("VIEWER"));

        whEastId = UUID.randomUUID();
        whWestId = UUID.randomUUID();
        prodAId = UUID.randomUUID();
        prodBId = UUID.randomUUID();

        when(inventoryClient.getWarehouse(whEastId))
                .thenReturn(new WarehouseSnapshot(whEastId, "WH-EAST", "Newark Hub", "ACTIVE"));
        when(inventoryClient.getWarehouse(whWestId))
                .thenReturn(new WarehouseSnapshot(whWestId, "WH-WEST", "Los Angeles Hub", "ACTIVE"));
        when(inventoryClient.getProduct(prodAId))
                .thenReturn(new ProductSnapshot(prodAId, "SKU-A-100", "Server Switch", new BigDecimal("19.9950"), "USD", true));
        when(inventoryClient.getProduct(prodBId))
                .thenReturn(new ProductSnapshot(prodBId, "SKU-B-200", "Fiber Optic Cable", new BigDecimal("5.5000"), "USD", true));
    }

    @Test
    void fullMultiItemOrderCreationMonetaryTotalsIdempotencyAndRbacHold() throws Exception {
        // VIEWER & INVENTORY_MANAGER blocked from creating customers or orders (read allowed)
        String custBody = """
                {
                  "customerCode": "CUST-ENT-01",
                  "fullName": "Alice Buyer",
                  "email": "alice@acme.local",
                  "companyName": "Acme Corp",
                  "shippingAddress": "100 Harbor Blvd",
                  "active": true
                }
                """;
        mockMvc.perform(post("/api/v1/orders/customers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(custBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/orders/customers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(custBody))
                .andExpect(status().isForbidden());

        MvcResult custRes = mockMvc.perform(post("/api/v1/orders/customers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(custBody))
                .andExpect(status().isCreated())
                .andReturn();
        UUID customerId = UUID.fromString(readData(custRes).path("id").asText());

        UUID resA = UUID.randomUUID();
        UUID resB = UUID.randomUUID();
        when(inventoryClient.reserveStock(eq(prodAId), eq(whEastId), eq(3), anyString(), anyString(), any()))
                .thenReturn(new InventoryReservationSnapshot(resA, "k1", "ORD", prodAId, whEastId, 3, "RESERVED", Instant.now().plusSeconds(900)));
        when(inventoryClient.reserveStock(eq(prodBId), eq(whWestId), eq(2), anyString(), anyString(), any()))
                .thenReturn(new InventoryReservationSnapshot(resB, "k2", "ORD", prodBId, whWestId, 2, "RESERVED", Instant.now().plusSeconds(900)));

        String orderPayload = """
                {
                  "customerId": "%s",
                  "warehouseId": "%s",
                  "idempotencyKey": "ord-idem-100",
                  "notes": "Priority allocation",
                  "items": [
                    { "productId": "%s", "quantity": 3 },
                    { "productId": "%s", "warehouseId": "%s", "quantity": 2 }
                  ]
                }
                """.formatted(customerId, whEastId, prodAId, prodBId, whWestId);

        // Unauthorized / read-only users blocked
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderPayload))
                .andExpect(status().isForbidden());

        // Authorized OPERATIONS_MANAGER submits multi-item order across explicit warehouses
        // Monetary check: (19.9950 * 3) + (5.5000 * 2) = 59.9850 + 11.0000 = 70.9850
        // Tax (10%): 7.0985; Shipping: 12.5000 -> Total: 90.5835
        MvcResult created = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("AWAITING_PAYMENT"))
                .andExpect(jsonPath("$.data.subtotalAmount").value(70.985))
                .andExpect(jsonPath("$.data.taxAmount").value(7.0985))
                .andExpect(jsonPath("$.data.shippingAmount").value(12.5))
                .andExpect(jsonPath("$.data.totalAmount").value(90.5835))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.statusHistory.length()").value(4))
                .andReturn();
        String orderId = readData(created).path("id").asText();

        // Duplicate order request with SAME idempotencyKey replays exact committed order cleanly
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(orderId));
        verify(inventoryClient, times(2)).reserveStock(any(), any(), anyInt(), anyString(), anyString(), any());

        // Duplicate key with DIFFERENT payload returns 409 CONFLICT
        String conflictingPayload = orderPayload.replace("\"quantity\": 2", "\"quantity\": 5");
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(conflictingPayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        // FINANCE_MANAGER & VIEWER can read order ledger & summary
        mockMvc.perform(get("/api/v1/orders/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeManagerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.awaitingPaymentCount").value(1));

        mockMvc.perform(get("/api/v1/orders/" + orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].sku").value("SKU-A-100"))
                .andExpect(jsonPath("$.data.operationIntents.length()").value(2));

        // Invalid transition check directly on domain entity and API (cannot retry AWAITING_PAYMENT order)
        mockMvc.perform(post("/api/v1/orders/" + orderId + "/retry")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isConflict());

        Order persisted = orderRepository.findById(UUID.fromString(orderId)).orElseThrow();
        assertThatThrownBy(() -> persisted.transitionTo(OrderStatus.CREATED, "Illegal backwards jump"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Invalid order state transition");
    }

    @Test
    void partialFailureCompensatesReservedItemsAndRetryRecoverySucceeds() throws Exception {
        UUID customerId = createTestCustomer("CUST-COMP-1", "comp@acme.local");

        UUID res1Id = UUID.randomUUID();
        when(inventoryClient.reserveStock(eq(prodAId), eq(whEastId), eq(2), anyString(), anyString(), any()))
                .thenReturn(new InventoryReservationSnapshot(res1Id, "k1", "ORD", prodAId, whEastId, 2, "RESERVED", Instant.now().plusSeconds(900)));
        when(inventoryClient.reserveStock(eq(prodBId), eq(whEastId), eq(50), anyString(), anyString(), any()))
                .thenThrow(new InventoryClientException(FailureCategory.TERMINAL_INSUFFICIENT_STOCK, ErrorCode.INSUFFICIENT_STOCK, 409, "Insufficient stock for SKU-B-200"));
        when(inventoryClient.releaseReservation(eq(res1Id), anyString()))
                .thenReturn(new InventoryReservationSnapshot(res1Id, "k1", "ORD", prodAId, whEastId, 2, "RELEASED", Instant.now().plusSeconds(900)));

        OrderDetailResponse failed = orchestrationService.createOrder(new CreateOrderRequest(
                customerId,
                whEastId,
                "ord-partial-fail-01",
                null,
                List.of(new OrderItemRequest(prodAId, null, 2), new OrderItemRequest(prodBId, null, 50))
        ), new ActorContext("u1", "ops@orderflow.local"));

        assertThat(failed.status()).isEqualTo(OrderStatus.INVENTORY_FAILED);
        assertThat(failed.failureReason()).contains("Insufficient stock for SKU-B-200");
        assertThat(failed.items()).extracting(i -> i.reservationStatus().name())
                .containsExactly("RELEASED", "FAILED");
        verify(inventoryClient).releaseReservation(eq(res1Id), anyString());

        // Now warehouse replenishes stock; admin triggers retry recovery!
        reset(inventoryClient);
        UUID newRes1 = UUID.randomUUID();
        UUID newRes2 = UUID.randomUUID();
        when(inventoryClient.reserveStock(eq(prodAId), eq(whEastId), eq(2), anyString(), anyString(), any()))
                .thenReturn(new InventoryReservationSnapshot(newRes1, "rk1", "ORD", prodAId, whEastId, 2, "RESERVED", Instant.now().plusSeconds(900)));
        when(inventoryClient.reserveStock(eq(prodBId), eq(whEastId), eq(50), anyString(), anyString(), any()))
                .thenReturn(new InventoryReservationSnapshot(newRes2, "rk2", "ORD", prodBId, whEastId, 50, "RESERVED", Instant.now().plusSeconds(900)));

        MvcResult recovered = mockMvc.perform(post("/api/v1/orders/" + failed.id() + "/retry")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("AWAITING_PAYMENT"))
                .andReturn();

        OrderDetailResponse recDetail = objectMapper.treeToValue(readData(recovered), OrderDetailResponse.class);
        assertThat(recDetail.items()).allSatisfy(i -> assertThat(i.reservationStatus().name()).isEqualTo("RESERVED"));

        // Cancel order -> CANCELLATION_PENDING -> CANCELLED and releases both active reservations
        when(inventoryClient.releaseReservation(eq(newRes1), anyString()))
                .thenReturn(new InventoryReservationSnapshot(newRes1, "rk1", "ORD", prodAId, whEastId, 2, "RELEASED", Instant.now().plusSeconds(900)));
        when(inventoryClient.releaseReservation(eq(newRes2), anyString()))
                .thenReturn(new InventoryReservationSnapshot(newRes2, "rk2", "ORD", prodBId, whEastId, 50, "RELEASED", Instant.now().plusSeconds(900)));

        mockMvc.perform(post("/api/v1/orders/" + failed.id() + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Customer cancelled after replenishment\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.items[0].reservationStatus").value("RELEASED"))
                .andExpect(jsonPath("$.data.items[1].reservationStatus").value("RELEASED"));

        // Re-cancelling terminal CANCELLED order rejected cleanly with 409
        mockMvc.perform(post("/api/v1/orders/" + failed.id() + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt))
                .andExpect(status().isConflict());
    }

    @Test
    void lostResponsesInventoryOutageRestartRecoveryExpirationAndDbRollbackWorkCleanly() {
        UUID customerId = createTestCustomer("CUST-REC-1", "rec@acme.local");

        // 1. Inventory temporarily unavailable (503) during initial reserve -> order stays recoverable in INVENTORY_PENDING
        when(inventoryClient.reserveStock(eq(prodAId), eq(whEastId), eq(4), anyString(), anyString(), any()))
                .thenThrow(new InventoryClientException(FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503, "Inventory unavailable"));

        OrderDetailResponse pendingOrder = orchestrationService.createOrder(new CreateOrderRequest(
                customerId, whEastId, "ord-outage-01", null, List.of(new OrderItemRequest(prodAId, null, 4))
        ), new ActorContext("u1", "ops@orderflow.local"));

        assertThat(pendingOrder.status()).isEqualTo(OrderStatus.INVENTORY_PENDING);
        assertThat(pendingOrder.operationIntents().get(0).status()).isEqualTo(OperationIntentStatus.FAILED_RETRYABLE);
        assertThat(pendingOrder.operationIntents().get(0).attemptCount()).isEqualTo(1);

        // 2. Restart / Reconciliation recovery when Inventory ACTUALLY succeeded on the lost call (found via by-key lookup!)
        UUID lostResId = UUID.randomUUID();
        String itemKey = pendingOrder.items().get(0).reservationIdempotencyKey();
        when(inventoryClient.findReservationByKey(itemKey))
                .thenReturn(Optional.of(new InventoryReservationSnapshot(
                        lostResId, itemKey, pendingOrder.orderNumber(), prodAId, whEastId, 4, "RESERVED", Instant.now().plusSeconds(900)
                )));

        var sweep1 = orchestrationService.reconcilePendingAndExpiredOrders();
        assertThat(sweep1.ordersReconciled()).isEqualTo(1);
        OrderDetailResponse recoveredAfterRestart = orchestrationService.getOrder(pendingOrder.id());
        assertThat(recoveredAfterRestart.status()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(recoveredAfterRestart.items().get(0).reservationId()).isEqualTo(lostResId);
        assertThat(recoveredAfterRestart.operationIntents().get(0).status()).isEqualTo(OperationIntentStatus.SUCCEEDED);

        // 3. Cancellation when Inventory temporarily 503 -> CANCELLATION_PENDING -> Reconciler finishes CANCELLED once back up
        when(inventoryClient.releaseReservation(eq(lostResId), anyString()))
                .thenThrow(new InventoryClientException(FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503, "Release timeout"));

        OrderDetailResponse cancelPending = orchestrationService.cancelOrder(pendingOrder.id(), "Cancel during outage", new ActorContext("u1", "ops@orderflow.local"));
        assertThat(cancelPending.status()).isEqualTo(OrderStatus.CANCELLATION_PENDING);

        when(inventoryClient.releaseReservation(eq(lostResId), anyString()))
                .thenReturn(new InventoryReservationSnapshot(lostResId, itemKey, pendingOrder.orderNumber(), prodAId, whEastId, 4, "RELEASED", Instant.now().plusSeconds(900)));

        orchestrationService.reconcilePendingAndExpiredOrders();
        assertThat(orchestrationService.getOrder(pendingOrder.id()).status()).isEqualTo(OrderStatus.CANCELLED);

        // 4. Expired reservation reconciliation (Item A expired on Inventory while Item B still RESERVED -> Item B released & Order -> EXPIRED)
        UUID expResA = UUID.randomUUID();
        UUID activeResB = UUID.randomUUID();
        when(inventoryClient.reserveStock(eq(prodAId), eq(whEastId), eq(1), anyString(), anyString(), any()))
                .thenReturn(new InventoryReservationSnapshot(expResA, "ka", "ORD", prodAId, whEastId, 1, "RESERVED", Instant.now().plusSeconds(900)));
        when(inventoryClient.reserveStock(eq(prodBId), eq(whEastId), eq(1), anyString(), anyString(), any()))
                .thenReturn(new InventoryReservationSnapshot(activeResB, "kb", "ORD", prodBId, whEastId, 1, "RESERVED", Instant.now().plusSeconds(900)));

        OrderDetailResponse expCandidate = orchestrationService.createOrder(new CreateOrderRequest(
                customerId, whEastId, "ord-exp-01", null,
                List.of(new OrderItemRequest(prodAId, null, 1), new OrderItemRequest(prodBId, null, 1))
        ), new ActorContext("u1", "ops@orderflow.local"));

        Order orderEntity = orderRepository.findById(expCandidate.id()).orElseThrow();
        ReflectionTestUtils.setField(orderEntity, "reservationExpiresAt", Instant.now().minusSeconds(30));
        orderRepository.saveAndFlush(orderEntity);

        when(inventoryClient.getReservation(expResA))
                .thenReturn(Optional.of(new InventoryReservationSnapshot(expResA, "ka", "ORD", prodAId, whEastId, 1, "EXPIRED", Instant.now().minusSeconds(10))));
        when(inventoryClient.getReservation(activeResB))
                .thenReturn(Optional.of(new InventoryReservationSnapshot(activeResB, "kb", "ORD", prodBId, whEastId, 1, "RESERVED", Instant.now().plusSeconds(300))));
        when(inventoryClient.releaseReservation(eq(activeResB), anyString()))
                .thenReturn(new InventoryReservationSnapshot(activeResB, "kb", "ORD", prodBId, whEastId, 1, "RELEASED", Instant.now().plusSeconds(300)));

        var expSweep = orchestrationService.reconcilePendingAndExpiredOrders();
        assertThat(expSweep.expiredOrdersClosed()).isEqualTo(1);
        OrderDetailResponse expiredOrder = orchestrationService.getOrder(expCandidate.id());
        assertThat(expiredOrder.status()).isEqualTo(OrderStatus.EXPIRED);
        verify(inventoryClient).releaseReservation(eq(activeResB), anyString());

        // 5. Database rollback verification on local constraint failure inside transaction
        long ordersBefore = orderRepository.count();
        long intentsBefore = intentRepository.count();
        assertThatThrownBy(() -> stateStore.persistNewOrderWithIntents(
                customerId, whEastId, "WH-EAST", "USD",
                new BigDecimal("-5.0000"), BigDecimal.ZERO, BigDecimal.ZERO, null,
                "ord-rollback-test", "hash",
                List.of(new ValidatedOrderLineSpec(prodAId, whEastId, "WH-EAST", "SKU-A", "Item", new BigDecimal("10.00"), "USD", 1)),
                3, new ActorContext("u1", "ops@orderflow.local"), "corr-rb"
        )).isInstanceOf(RuntimeException.class);
        assertThat(orderRepository.count()).isEqualTo(ordersBefore);
        assertThat(intentRepository.count()).isEqualTo(intentsBefore);
    }

    @Test
    void paymentLockBlocksConcurrentCancelAndPartialConfirmationReversesItemsSafely() throws Exception {
        UUID customerId = createTestCustomer("CUST-PAY-01", "pay.buyer@acme.local");
        UUID whId = UUID.randomUUID();
        UUID prodAId = UUID.randomUUID();
        UUID prodBId = UUID.randomUUID();
        UUID resA1 = UUID.randomUUID();
        UUID resB1 = UUID.randomUUID();
        String opsJwt = signToken("ops@orderflow.local", List.of("OPERATIONS_MANAGER"));
        String adminJwt = signToken("admin@orderflow.local", List.of("ADMIN"));
        String svcPayToken = signServiceToken("payment-service", List.of(SecurityConstants.SCOPE_PAYMENT_ORCHESTRATION));

        when(inventoryClient.getWarehouse(whId))
                .thenReturn(new WarehouseSnapshot(whId, "WH-PAY", "Pay Hub", "ACTIVE"));
        when(inventoryClient.getProduct(prodAId))
                .thenReturn(new ProductSnapshot(prodAId, "SKU-PAY-A", "Switch A", new BigDecimal("100.00"), "USD", true));
        when(inventoryClient.getProduct(prodBId))
                .thenReturn(new ProductSnapshot(prodBId, "SKU-PAY-B", "Cable B", new BigDecimal("50.00"), "USD", true));
        when(inventoryClient.reserveStock(eq(prodAId), eq(whId), eq(1), anyString(), anyString(), anyInt()))
                .thenReturn(new InventoryReservationSnapshot(resA1, "kp1", "ORD", prodAId, whId, 1, "RESERVED", Instant.now().plusSeconds(600)));
        when(inventoryClient.reserveStock(eq(prodBId), eq(whId), eq(2), anyString(), anyString(), anyInt()))
                .thenReturn(new InventoryReservationSnapshot(resB1, "kp2", "ORD", prodBId, whId, 2, "RESERVED", Instant.now().plusSeconds(600)));

        MvcResult createdRes = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "customerId": "%s",
                                  "warehouseId": "%s",
                                  "idempotencyKey": "ord-pay-partial-1",
                                  "items": [
                                    {"productId": "%s", "quantity": 1},
                                    {"productId": "%s", "quantity": 2}
                                  ]
                                }
                                """.formatted(customerId, whId, prodAId, prodBId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("AWAITING_PAYMENT"))
                .andReturn();
        UUID orderId = UUID.fromString(readData(createdRes).path("id").asText());
        BigDecimal total = new BigDecimal(readData(createdRes).path("totalAmount").asText());

        // External/ADMIN user JWT is forbidden on internal payment coordination endpoints
        mockMvc.perform(get("/api/v1/orders/internal/" + orderId + "/payment-context")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isForbidden());

        UUID paymentId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/orders/internal/" + orderId + "/payment-lock")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + svcPayToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentId\":\"" + paymentId + "\",\"paymentStatus\":\"PENDING\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAYMENT_PENDING"));

        // Concurrent cancel MUST be rejected with 409 CONFLICT while order is locked in PAYMENT_PENDING
        mockMvc.perform(post("/api/v1/orders/" + orderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Race cancel attempt\"}"))
                .andExpect(status().isConflict());

        // Partial confirmation failure: Item 1 confirms cleanly, Item 2 fails as expired -> Item 1 reversed automatically!
        when(inventoryClient.confirmReservation(eq(resA1), anyString()))
                .thenReturn(new InventoryReservationSnapshot(resA1, "kp1", "ORD", prodAId, whId, 1, "CONFIRMED", Instant.now().plusSeconds(600)));
        when(inventoryClient.confirmReservation(eq(resB1), anyString()))
                .thenThrow(new InventoryClientException(FailureCategory.TERMINAL_CONFLICT, ErrorCode.CONFLICT, 409, "Reservation has already expired"));
        when(inventoryClient.reverseConfirmation(eq(resA1), anyString()))
                .thenReturn(new InventoryReservationSnapshot(resA1, "kp1", "ORD", prodAId, whId, 1, "REVERSED", Instant.now().plusSeconds(600)));

        mockMvc.perform(post("/api/v1/orders/internal/" + orderId + "/payment-captured-confirm")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + svcPayToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "paymentId": "%s",
                                  "capturedAmount": %s,
                                  "currency": "USD",
                                  "providerTransactionRef": "SIM-CAP-PARTIAL"
                                }
                                """.formatted(paymentId, total)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("COMPENSATION_REQUIRED"))
                .andExpect(jsonPath("$.data.expiredDuringConfirmation").value(true));

        verify(inventoryClient).reverseConfirmation(eq(resA1), anyString());
        OrderDetailResponse compOrder = orchestrationService.getOrder(orderId);
        assertThat(compOrder.status()).isEqualTo(OrderStatus.COMPENSATION_REQUIRED);
        assertThat(compOrder.items().get(0).reservationStatus().name()).isEqualTo("REVERSED");
        assertThat(compOrder.items().get(1).reservationStatus().name()).isEqualTo("EXPIRED");

        mockMvc.perform(post("/api/v1/orders/internal/" + orderId + "/payment-compensated")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + svcPayToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "paymentId": "%s",
                                  "paymentStatus": "REFUNDED",
                                  "refundedAmount": %s,
                                  "compensationCompleted": true,
                                  "expiredDuringConfirmation": true,
                                  "reason": "Full refund settled"
                                }
                                """.formatted(paymentId, total)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EXPIRED"))
                .andExpect(jsonPath("$.data.paymentStatus").value("REFUNDED"));
    }

    private static String signServiceToken(String clientId, List<String> scopes) throws Exception {
        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder()
                        .jwtID(UUID.randomUUID().toString())
                        .issuer("https://auth.orderflow.local")
                        .audience("orderflow-api")
                        .subject("service:" + clientId)
                        .issueTime(Date.from(Instant.now().minusSeconds(5)))
                        .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                        .claim(SecurityConstants.CLAIM_TOKEN_TYPE, SecurityConstants.TOKEN_TYPE_SERVICE)
                        .claim(SecurityConstants.CLAIM_SCOPES, scopes)
                        .claim(SecurityConstants.CLAIM_SESSION_ID, "svc-" + UUID.randomUUID())
                        .build()
        );
        signed.sign(new RSASSASigner((RSAPrivateKey) RSA_KEY_PAIR.getPrivate()));
        return signed.serialize();
    }

    private UUID createTestCustomer(String code, String email) {
        return customerRepository.saveAndFlush(new com.orderflow.order.domain.Customer(
                code, "Test Customer " + code, email, null, "Test Co", "100 Main St", null, true
        )).getId();
    }

    private JsonNode readData(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String signToken(String email, List<String> roles) throws Exception {
        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder()
                        .jwtID(UUID.randomUUID().toString())
                        .issuer("https://auth.orderflow.local")
                        .audience("orderflow-api")
                        .subject(UUID.randomUUID().toString())
                        .issueTime(Date.from(Instant.now().minusSeconds(5)))
                        .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                        .claim(SecurityConstants.CLAIM_EMAIL, email)
                        .claim(SecurityConstants.CLAIM_ROLES, roles)
                        .claim(SecurityConstants.CLAIM_SESSION_ID, UUID.randomUUID().toString())
                        .build()
        );
        signed.sign(new RSASSASigner((RSAPrivateKey) RSA_KEY_PAIR.getPrivate()));
        return signed.serialize();
    }
}
