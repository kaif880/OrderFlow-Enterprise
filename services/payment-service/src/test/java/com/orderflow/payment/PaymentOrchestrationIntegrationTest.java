package com.orderflow.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.payment.client.OrderClient;
import com.orderflow.payment.client.OrderClient.OrderCaptureConfirmResult;
import com.orderflow.payment.client.OrderClient.OrderPaymentContext;
import com.orderflow.payment.client.OrderClientException;
import com.orderflow.payment.client.OrderClientException.FailureCategory;
import com.orderflow.payment.config.PaymentProperties;
import com.orderflow.payment.domain.PaymentOrderSyncStatus;
import com.orderflow.payment.domain.PaymentStatus;
import com.orderflow.payment.dto.PaymentDtos.ActorContext;
import com.orderflow.payment.dto.PaymentDtos.CreatePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.PaymentDetailResponse;
import com.orderflow.payment.provider.PaymentProviderPort;
import com.orderflow.payment.repository.PaymentAttemptRepository;
import com.orderflow.payment.repository.PaymentIdempotencyKeyRepository;
import com.orderflow.payment.repository.PaymentRepository;
import com.orderflow.payment.repository.PaymentStatusHistoryRepository;
import com.orderflow.payment.repository.PaymentTransactionRepository;
import com.orderflow.payment.repository.RefundRepository;
import com.orderflow.payment.service.PaymentOrchestrationService;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentOrchestrationIntegrationTest {

    private static final KeyPair RSA_KEY_PAIR = generateKeyPair();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(RSA_KEY_PAIR.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        registry.add("orderflow.security.jwt.public-key-pem", () -> pem);
        registry.add("orderflow.payment.sync-max-attempts", () -> "1");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PaymentOrchestrationService orchestrationService;
    @Autowired private PaymentProperties paymentProperties;
    @Autowired private PaymentProviderPort providerPort;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentAttemptRepository attemptRepository;
    @Autowired private PaymentTransactionRepository transactionRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private PaymentIdempotencyKeyRepository idempotencyKeyRepository;
    @Autowired private PaymentStatusHistoryRepository historyRepository;

    @MockitoBean private OrderClient orderClient;

    private String adminJwt;
    private String financeJwt;
    private String opsJwt;
    private String viewerJwt;

    @BeforeEach
    void setUp() throws Exception {
        reset(orderClient);
        providerPort.clearLedger();
        paymentProperties.getSimulation().setControlsEnabled(true);
        paymentProperties.setSyncMaxAttempts(1);
        historyRepository.deleteAll();
        idempotencyKeyRepository.deleteAll();
        refundRepository.deleteAll();
        transactionRepository.deleteAll();
        attemptRepository.deleteAll();
        paymentRepository.deleteAll();

        adminJwt = signToken("admin@orderflow.local", List.of("ADMIN"));
        financeJwt = signToken("finance@orderflow.local", List.of("FINANCE_MANAGER"));
        opsJwt = signToken("ops@orderflow.local", List.of("OPERATIONS_MANAGER"));
        viewerJwt = signToken("viewer@orderflow.local", List.of("VIEWER"));
    }

    @Test
    void rbacAuthoritativeTotalsSensitivityGuardsAndFullRefundLifecycle() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        OrderPaymentContext ctx = new OrderPaymentContext(
                orderId, "ORD-20261203-AA11", customerId, "CUST-01", "Alice Buyer", "alice@acme.local",
                "AWAITING_PAYMENT", "USD", new BigDecimal("250.00"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("250.00"),
                Instant.now().plusSeconds(900), null, null, BigDecimal.ZERO, BigDecimal.ZERO
        );
        when(orderClient.getPaymentContext(orderId)).thenReturn(ctx);
        when(orderClient.lockOrderForPayment(eq(orderId), any(), anyString(), anyString(), anyString())).thenReturn(ctx);
        when(orderClient.confirmOrderAfterCapture(eq(orderId), any(), eq(new BigDecimal("250.0000")), eq("USD"), anyString(), anyString(), anyString()))
                .thenReturn(new OrderCaptureConfirmResult(orderId, "ORD-20261203-AA11", "CONFIRMED", "CONFIRMED", false, null));

        // 1. RBAC: VIEWER is blocked even on reads; OPERATIONS_MANAGER has read-only access, denied mutations
        mockMvc.perform(get("/api/v1/payments/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/payments/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsJwt))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId":"%s",
                                  "idempotencyKey":"pay-rbac-block",
                                  "paymentMethod":"SIMULATED_CARD",
                                  "paymentTokenRef":"SIM-TOK-4242",
                                  "captureImmediately":true
                                }
                                """.formatted(orderId)))
                .andExpect(status().isForbidden());

        // 2. Internal endpoint blocked for ADMIN user JWT, permitted for SCOPE_ORDER_ORCHESTRATION service JWT
        mockMvc.perform(get("/api/v1/payments/internal/by-order/" + orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isForbidden());

        // 3. Reject raw PAN/CVV tokens immediately
        mockMvc.perform(post("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId":"%s",
                                  "idempotencyKey":"pay-bad-pan",
                                  "paymentMethod":"SIMULATED_CARD",
                                  "paymentTokenRef":"4111-1111-1111-1111",
                                  "captureImmediately":true
                                }
                                """.formatted(orderId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        // 4. Simulation overrides strictly rejected with 403 when simulation controls are disabled
        paymentProperties.getSimulation().setControlsEnabled(false);
        mockMvc.perform(post("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId":"%s",
                                  "idempotencyKey":"pay-sim-disabled",
                                  "paymentMethod":"SIMULATED_CARD",
                                  "paymentTokenRef":"SIM-TOK-4242",
                                  "captureImmediately":true,
                                  "simulationScenario":"DECLINED"
                                }
                                """.formatted(orderId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        paymentProperties.getSimulation().setControlsEnabled(true);

        // 5. Successful FINANCE_MANAGER capture using authoritative order amount (ignores spoofed fields if sent)
        MvcResult capRes = mockMvc.perform(post("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId":"%s",
                                  "idempotencyKey":"pay-cap-ok-1",
                                  "paymentMethod":"SIMULATED_CARD",
                                  "paymentTokenRef":"SIM-TOK-VISA-4242",
                                  "captureImmediately":true
                                }
                                """.formatted(orderId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CAPTURED"))
                .andExpect(jsonPath("$.data.orderSyncStatus").value("SYNCHRONIZED"))
                .andExpect(jsonPath("$.data.capturedAmount").value(250.0))
                .andReturn();
        UUID paymentId = UUID.fromString(readData(capRes).path("id").asText());
        verify(orderClient).lockOrderForPayment(eq(orderId), eq(paymentId), eq("PENDING"), anyString(), anyString());

        // Duplicate idempotency key returns identical payment; mismatched payload -> 409 CONFLICT
        mockMvc.perform(post("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId":"%s",
                                  "idempotencyKey":"pay-cap-ok-1",
                                  "paymentMethod":"SIMULATED_CARD",
                                  "paymentTokenRef":"SIM-TOK-VISA-4242",
                                  "captureImmediately":true
                                }
                                """.formatted(orderId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(paymentId.toString()));

        mockMvc.perform(post("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId":"%s",
                                  "idempotencyKey":"pay-cap-ok-1",
                                  "paymentMethod":"SIMULATED_ACH",
                                  "paymentTokenRef":"SIM-TOK-DIFF",
                                  "captureImmediately":true
                                }
                                """.formatted(orderId)))
                .andExpect(status().isConflict());

        // Invalid state transition: cannot void or capture an already CAPTURED payment
        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/void")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/capture")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt))
                .andExpect(status().isConflict());

        // 6. Partial refund ($100), excessive refund rejection ($200 > $150 remaining), then full remaining refund ($150)
        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"ref-100\",\"amount\":100.00,\"reason\":\"Partial item return\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.refundType").value("PARTIAL"));

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"ref-over\",\"amount\":200.00,\"reason\":\"Exceeds balance\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"ref-150\",\"amount\":150.00,\"reason\":\"Remainder refund\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"));

        PaymentDetailResponse finalPay = orchestrationService.getPayment(paymentId);
        assertThat(finalPay.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(finalPay.refundedAmount()).isEqualByComparingTo("250.0000");
        assertThat(finalPay.refundableAmount()).isEqualByComparingTo("0.0000");

        // Internal service token can look up by order
        String orderSvcToken = signServiceToken("order-service", List.of(SecurityConstants.SCOPE_ORDER_ORCHESTRATION));
        mockMvc.perform(get("/api/v1/payments/internal/by-order/" + orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + orderSvcToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFUNDED"));
    }

    @Test
    void authVoidDeclineTimeoutLostResponseAndInventoryFailureCompensationFlows() throws Exception {
        ActorContext financeActor = new ActorContext("fin-1", "finance@orderflow.local");

        // Case A: Authorize-only -> Void releases order lock cleanly
        UUID orderAuthVoid = UUID.randomUUID();
        OrderPaymentContext ctxA = orderCtx(orderAuthVoid, "ORD-AUTH-VOID", "120.00");
        when(orderClient.getPaymentContext(orderAuthVoid)).thenReturn(ctxA);
        when(orderClient.lockOrderForPayment(eq(orderAuthVoid), any(), anyString(), anyString(), anyString())).thenReturn(ctxA);

        PaymentDetailResponse authOnly = orchestrationService.createPayment(new CreatePaymentRequest(
                orderAuthVoid, "pay-auth-void-1", "SIMULATED_CARD", "SIM-TOK-AUTH", false, null
        ), financeActor);
        assertThat(authOnly.status()).isEqualTo(PaymentStatus.AUTHORIZED);
        verify(orderClient).notifyPaymentAuthorized(eq(orderAuthVoid), eq(authOnly.id()), anyString(), anyString(), anyString());

        PaymentDetailResponse voided = orchestrationService.voidPayment(authOnly.id(), "Operator cancelled authorization", financeActor);
        assertThat(voided.status()).isEqualTo(PaymentStatus.VOIDED);
        verify(orderClient).notifyPaymentReleased(eq(orderAuthVoid), eq(authOnly.id()), eq("VOIDED"), anyString(), anyString(), anyString());

        // Case B: Decline (INSUFFICIENT_FUNDS) -> FAILED, then retry with SUCCESS -> CAPTURED & CONFIRMED
        UUID orderDecline = UUID.randomUUID();
        OrderPaymentContext ctxB = orderCtx(orderDecline, "ORD-DECLINE-RETRY", "300.00");
        when(orderClient.getPaymentContext(orderDecline)).thenReturn(ctxB);
        when(orderClient.lockOrderForPayment(eq(orderDecline), any(), anyString(), anyString(), anyString())).thenReturn(ctxB);
        when(orderClient.confirmOrderAfterCapture(eq(orderDecline), any(), any(), eq("USD"), anyString(), anyString(), anyString()))
                .thenReturn(new OrderCaptureConfirmResult(orderDecline, "ORD-DECLINE-RETRY", "CONFIRMED", "CONFIRMED", false, null));

        PaymentDetailResponse declined = orchestrationService.createPayment(new CreatePaymentRequest(
                orderDecline, "pay-decline-1", "SIMULATED_CARD", "SIM-TOK-LOW", true,
                com.orderflow.payment.domain.SimulationScenario.INSUFFICIENT_FUNDS
        ), financeActor);
        assertThat(declined.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(declined.failureCode()).isEqualTo("INSUFFICIENT_FUNDS");
        verify(orderClient).notifyPaymentFailed(eq(orderDecline), eq(declined.id()), anyString(), anyString(), anyString());

        PaymentDetailResponse retried = orchestrationService.retryPayment(declined.id(),
                new com.orderflow.payment.dto.PaymentDtos.RetryPaymentRequest(
                        com.orderflow.payment.domain.SimulationScenario.SUCCESS, "Retry with funded token"), financeActor);
        assertThat(retried.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(retried.orderSyncStatus()).isEqualTo(PaymentOrderSyncStatus.SYNCHRONIZED);

        // Case C: LOST_RESPONSE on sync=1 leaves PENDING + FAILED_RETRYABLE, reconciler recovers committed provider TX without double charge!
        UUID orderLost = UUID.randomUUID();
        OrderPaymentContext ctxC = orderCtx(orderLost, "ORD-LOST-REC", "180.00");
        when(orderClient.getPaymentContext(orderLost)).thenReturn(ctxC);
        when(orderClient.lockOrderForPayment(eq(orderLost), any(), anyString(), anyString(), anyString())).thenReturn(ctxC);
        when(orderClient.confirmOrderAfterCapture(eq(orderLost), any(), any(), eq("USD"), anyString(), anyString(), anyString()))
                .thenReturn(new OrderCaptureConfirmResult(orderLost, "ORD-LOST-REC", "CONFIRMED", "CONFIRMED", false, null));

        PaymentDetailResponse lostPending = orchestrationService.createPayment(new CreatePaymentRequest(
                orderLost, "pay-lost-1", "SIMULATED_CARD", "SIM-TOK-LOST", true,
                com.orderflow.payment.domain.SimulationScenario.LOST_RESPONSE
        ), financeActor);
        assertThat(lostPending.status()).isEqualTo(PaymentStatus.PENDING);

        // Make retry window immediately due and trigger reconciliation sweep
        var att = attemptRepository.findByPaymentIdOrderByCreatedAtAsc(lostPending.id()).get(0);
        org.springframework.test.util.ReflectionTestUtils.setField(att, "nextRetryAt", Instant.now().minusSeconds(5));
        attemptRepository.saveAndFlush(att);

        var sweep = orchestrationService.reconcilePendingPayments();
        assertThat(sweep.attemptsProcessed()).isGreaterThanOrEqualTo(1);
        PaymentDetailResponse recoveredLost = orchestrationService.getPayment(lostPending.id());
        assertThat(recoveredLost.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(recoveredLost.transactions().stream().filter(t -> t.transactionType().name().equals("CAPTURE")).count()).isEqualTo(1);

        // Case D: Capture succeeds, then Order Service reports inventory expired -> COMPENSATION_REQUIRED -> automatic compensating REFUND!
        UUID orderExpComp = UUID.randomUUID();
        OrderPaymentContext ctxD = orderCtx(orderExpComp, "ORD-EXP-COMP", "420.00");
        when(orderClient.getPaymentContext(orderExpComp)).thenReturn(ctxD);
        when(orderClient.lockOrderForPayment(eq(orderExpComp), any(), anyString(), anyString(), anyString())).thenReturn(ctxD);
        when(orderClient.confirmOrderAfterCapture(eq(orderExpComp), any(), any(), eq("USD"), anyString(), anyString(), anyString()))
                .thenReturn(new OrderCaptureConfirmResult(
                        orderExpComp, "ORD-EXP-COMP", "COMPENSATION_REQUIRED", "COMPENSATION_REQUIRED", true,
                        "Inventory reservation expired before confirmation"
                ));

        PaymentDetailResponse compensated = orchestrationService.createPayment(new CreatePaymentRequest(
                orderExpComp, "pay-exp-comp-1", "SIMULATED_CARD", "SIM-TOK-OK", true,
                com.orderflow.payment.domain.SimulationScenario.SUCCESS
        ), financeActor);
        assertThat(compensated.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(compensated.orderSyncStatus()).isEqualTo(PaymentOrderSyncStatus.COMPENSATED);
        assertThat(compensated.refundedAmount()).isEqualByComparingTo("420.0000");
        verify(orderClient).notifyOrderCompensated(eq(orderExpComp), eq(compensated.id()), eq(new BigDecimal("420.0000")), eq(true), anyString(), anyString(), anyString());

        // Case E: Capture succeeds while Order Service is temporarily unavailable (503) -> CONFIRM_PENDING -> recovered on reconciler sweep
        UUID orderDeferredSync = UUID.randomUUID();
        OrderPaymentContext ctxE = orderCtx(orderDeferredSync, "ORD-DEF-SYNC", "90.00");
        when(orderClient.getPaymentContext(orderDeferredSync)).thenReturn(ctxE);
        when(orderClient.lockOrderForPayment(eq(orderDeferredSync), any(), anyString(), anyString(), anyString())).thenReturn(ctxE);
        when(orderClient.confirmOrderAfterCapture(eq(orderDeferredSync), any(), any(), eq("USD"), anyString(), anyString(), anyString()))
                .thenThrow(new OrderClientException(FailureCategory.TRANSIENT_UNAVAILABLE, ErrorCode.DOWNSTREAM_UNAVAILABLE, 503, "Order Service restarting"))
                .thenReturn(new OrderCaptureConfirmResult(orderDeferredSync, "ORD-DEF-SYNC", "CONFIRMED", "CONFIRMED", false, null));

        PaymentDetailResponse confirmPending = orchestrationService.createPayment(new CreatePaymentRequest(
                orderDeferredSync, "pay-def-sync-1", "SIMULATED_CARD", "SIM-TOK-SYNC", true,
                com.orderflow.payment.domain.SimulationScenario.SUCCESS
        ), financeActor);
        assertThat(confirmPending.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(confirmPending.orderSyncStatus()).isEqualTo(PaymentOrderSyncStatus.CONFIRM_PENDING);

        attemptRepository.findByPaymentIdOrderByCreatedAtAsc(confirmPending.id()).stream()
                .filter(a -> a.getNextRetryAt() != null)
                .forEach(a -> {
                    org.springframework.test.util.ReflectionTestUtils.setField(a, "nextRetryAt", Instant.now().minusSeconds(5));
                    attemptRepository.saveAndFlush(a);
                });

        orchestrationService.reconcilePendingPayments();
        PaymentDetailResponse syncedAfterRecovery = orchestrationService.getPayment(confirmPending.id());
        assertThat(syncedAfterRecovery.orderSyncStatus()).isEqualTo(PaymentOrderSyncStatus.SYNCHRONIZED);
    }

    private static OrderPaymentContext orderCtx(UUID orderId, String num, String amount) {
        BigDecimal amt = new BigDecimal(amount);
        return new OrderPaymentContext(
                orderId, num, UUID.randomUUID(), "CUST-T", "Test Customer", "test@acme.local",
                "AWAITING_PAYMENT", "USD", amt, BigDecimal.ZERO, BigDecimal.ZERO, amt,
                Instant.now().plusSeconds(900), null, null, BigDecimal.ZERO, BigDecimal.ZERO
        );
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
}
