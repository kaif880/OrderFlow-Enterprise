package com.orderflow.payment.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.payment.client.OrderClient;
import com.orderflow.payment.client.OrderClient.OrderCaptureConfirmResult;
import com.orderflow.payment.client.OrderClient.OrderPaymentContext;
import com.orderflow.payment.client.OrderClientException;
import com.orderflow.payment.config.PaymentProperties;
import com.orderflow.payment.domain.Payment;
import com.orderflow.payment.domain.PaymentAttempt;
import com.orderflow.payment.domain.PaymentAttemptStatus;
import com.orderflow.payment.domain.PaymentAttemptType;
import com.orderflow.payment.domain.PaymentIdempotencyKey;
import com.orderflow.payment.domain.PaymentIdempotencyScope;
import com.orderflow.payment.domain.PaymentOrderSyncStatus;
import com.orderflow.payment.domain.PaymentStatus;
import com.orderflow.payment.domain.PaymentTransaction;
import com.orderflow.payment.domain.PaymentTransactionType;
import com.orderflow.payment.domain.Refund;
import com.orderflow.payment.domain.RefundStatus;
import com.orderflow.payment.domain.RefundType;
import com.orderflow.payment.domain.SimulationScenario;
import com.orderflow.payment.dto.PaymentDtos.ActorContext;
import com.orderflow.payment.dto.PaymentDtos.CapturePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.CompensatePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.CreatePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.CreateRefundRequest;
import com.orderflow.payment.dto.PaymentDtos.PaymentDetailResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentMetricsSummaryResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentReconciliationResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentSummaryItem;
import com.orderflow.payment.dto.PaymentDtos.PaymentTransactionResponse;
import com.orderflow.payment.dto.PaymentDtos.RefundResponse;
import com.orderflow.payment.dto.PaymentDtos.RetryPaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.SimulationCapabilitiesResponse;
import com.orderflow.payment.provider.PaymentProviderException;
import com.orderflow.payment.provider.PaymentProviderPort;
import com.orderflow.payment.provider.PaymentProviderPort.ProviderResult;
import com.orderflow.payment.repository.PaymentAttemptRepository;
import com.orderflow.payment.repository.PaymentRepository;
import com.orderflow.payment.repository.PaymentTransactionRepository;
import com.orderflow.payment.repository.RefundRepository;
import com.orderflow.payment.service.PaymentStateStore.CompensationPrepResult;
import com.orderflow.payment.service.PaymentStateStore.CreatedPaymentWithAttempt;
import com.orderflow.payment.service.PaymentStateStore.RefundPrepResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Coordinates idempotent payment authorization, capture, order inventory confirmation,
 * partial/full refunds, compensation, and restart-safe reconciliation.
 * Never holds database locks across external provider or inter-service calls.
 */
@Service
public class PaymentOrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentOrchestrationService.class);
    private static final Set<String> PAYMENT_SORT_FIELDS = Set.of("createdAt", "updatedAt", "paymentNumber", "amount", "status");
    private static final Set<String> TX_SORT_FIELDS = Set.of("occurredAt", "amount", "transactionType", "status");
    private static final Set<String> REFUND_SORT_FIELDS = Set.of("createdAt", "updatedAt", "amount", "status");
    private static final Pattern PAN_LIKE_PATTERN = Pattern.compile("(?<!\\d)(?:\\d[ -]?){13,19}(?!\\d)");
    private static final Pattern CVV_KEYWORD_PATTERN = Pattern.compile("(?i).*\\b(cvv|cvc|iban|routing)\\b.*");
    private static final ActorContext RECONCILER_ACTOR = new ActorContext("SYSTEM", "payment-reconciler@orderflow.local");

    private final PaymentStateStore stateStore;
    private final PaymentProviderPort providerPort;
    private final OrderClient orderClient;
    private final PaymentProperties paymentProperties;
    private final PaymentRepository paymentRepository;
    private final PaymentAttemptRepository attemptRepository;
    private final PaymentTransactionRepository transactionRepository;
    private final RefundRepository refundRepository;

    public PaymentOrchestrationService(
            PaymentStateStore stateStore,
            PaymentProviderPort providerPort,
            OrderClient orderClient,
            PaymentProperties paymentProperties,
            PaymentRepository paymentRepository,
            PaymentAttemptRepository attemptRepository,
            PaymentTransactionRepository transactionRepository,
            RefundRepository refundRepository
    ) {
        this.stateStore = stateStore;
        this.providerPort = providerPort;
        this.orderClient = orderClient;
        this.paymentProperties = paymentProperties;
        this.paymentRepository = paymentRepository;
        this.attemptRepository = attemptRepository;
        this.transactionRepository = transactionRepository;
        this.refundRepository = refundRepository;
    }

    public SimulationCapabilitiesResponse getSimulationStatus() {
        boolean enabled = paymentProperties.getSimulation().isControlsEnabled();
        return new SimulationCapabilitiesResponse(
                enabled,
                enabled ? List.of(SimulationScenario.values()) : List.of(SimulationScenario.SUCCESS)
        );
    }

    public PaymentDetailResponse createPayment(CreatePaymentRequest request, ActorContext actor) {
        SimulationScenario scenario = validateAndResolveScenario(request.simulationScenario());
        rejectSensitivePaymentMaterial(request.paymentMethod(), request.paymentTokenRef());

        String idempotencyKey = request.idempotencyKey().trim();
        boolean captureImmediately = request.captureImmediately() == null || request.captureImmediately();
        String method = request.paymentMethod().trim().toUpperCase();
        String tokenRef = request.paymentTokenRef().trim();
        String requestHash = PaymentMappers.sha256Hex(
                request.orderId() + "|" + method + "|" + tokenRef + "|" + captureImmediately
        );

        Optional<PaymentIdempotencyKey> existingKeyOpt = stateStore.findIdempotencyKey(idempotencyKey);
        if (existingKeyOpt.isPresent()) {
            PaymentIdempotencyKey existing = existingKeyOpt.get();
            if (!existing.getRequestHash().equals(requestHash)
                    || existing.getOperationScope() != PaymentIdempotencyScope.CREATE_PAYMENT) {
                throw new BusinessException(ErrorCode.CONFLICT, "Idempotency key already used with different payment payload");
            }
            return stateStore.loadPaymentDetail(existing.getPayment().getId());
        }

        OrderPaymentContext orderContext;
        try {
            orderContext = orderClient.getPaymentContext(request.orderId());
        } catch (OrderClientException ex) {
            throw new BusinessException(ex.getErrorCode(), ex.getMessage());
        }

        if (orderContext.totalAmount() == null || orderContext.totalAmount().signum() <= 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "Order total must be positive before initiating payment");
        }

        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        UUID preAssignedId = UUID.randomUUID();
        CreatedPaymentWithAttempt created;
        try {
            created = stateStore.persistNewPaymentWithAttempt(
                    preAssignedId,
                    orderContext,
                    idempotencyKey,
                    requestHash,
                    method,
                    tokenRef,
                    captureImmediately,
                    scenario,
                    paymentProperties.getIntentMaxAttempts(),
                    actor,
                    correlationId
            );
        } catch (DataIntegrityViolationException ex) {
            Optional<PaymentIdempotencyKey> winner = stateStore.findIdempotencyKey(idempotencyKey);
            if (winner.isPresent()) {
                if (!winner.get().getRequestHash().equals(requestHash)) {
                    throw new BusinessException(ErrorCode.CONFLICT, "Idempotency key already used with different payment payload");
                }
                return stateStore.loadPaymentDetail(winner.get().getPayment().getId());
            }
            throw new BusinessException(ErrorCode.CONFLICT, "Concurrent active payment already exists for order " + orderContext.orderNumber());
        }

        // Lock Order against concurrent cancellation BEFORE charging provider
        try {
            orderClient.lockOrderForPayment(orderContext.orderId(), created.paymentId(), "PENDING", actor.userId(), actor.email());
        } catch (OrderClientException ex) {
            stateStore.recordCancelSucceeded(
                    created.paymentId(),
                    "Order declined payment lock: " + ex.getMessage(),
                    actor,
                    correlationId
            );
            throw new BusinessException(ex.getErrorCode(), ex.getMessage());
        }

        executeAuthorizeOrCaptureAttempt(created.paymentId(), created.attemptId(), captureImmediately, scenario, actor, correlationId);
        return stateStore.loadPaymentDetail(created.paymentId());
    }

    public PaymentDetailResponse captureAuthorizedPayment(UUID paymentId, CapturePaymentRequest request, ActorContext actor) {
        String rawKey = request != null ? request.idempotencyKey() : null;
        if (rawKey != null && !rawKey.isBlank()) {
            String key = rawKey.trim();
            Optional<PaymentIdempotencyKey> existing = stateStore.findIdempotencyKey(key);
            if (existing.isPresent()) {
                PaymentIdempotencyKey k = existing.get();
                if (!k.getPayment().getId().equals(paymentId)
                        || k.getOperationScope() != PaymentIdempotencyScope.CAPTURE_PAYMENT) {
                    throw new BusinessException(ErrorCode.CONFLICT, "Capture idempotency key belongs to another operation");
                }
                return stateStore.loadPaymentDetail(paymentId);
            }
        }

        SimulationScenario scenario = validateAndResolveScenario(request != null ? request.simulationScenario() : null);
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);

        PaymentDetailResponse snapshot = stateStore.loadPaymentDetail(paymentId);
        if (snapshot.status() != PaymentStatus.AUTHORIZED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Only AUTHORIZED payments can be captured (current=" + snapshot.status() + ")");
        }

        // Re-verify / re-acquire lock on Order before capture to serialize against concurrent actions
        try {
            orderClient.lockOrderForPayment(snapshot.orderId(), paymentId, "AUTHORIZED", actor.userId(), actor.email());
        } catch (OrderClientException ex) {
            throw new BusinessException(ex.getErrorCode(), ex.getMessage());
        }

        String hash = PaymentMappers.sha256Hex("CAPTURE|" + paymentId);
        UUID attemptId;
        try {
            attemptId = stateStore.prepareCaptureAttemptForAuthorized(
                    paymentId, rawKey, hash, scenario, paymentProperties.getIntentMaxAttempts(), actor, correlationId
            );
        } catch (DataIntegrityViolationException ex) {
            return stateStore.loadPaymentDetail(paymentId);
        }

        executeCaptureOnlyAttempt(paymentId, attemptId, scenario, actor, correlationId);
        return stateStore.loadPaymentDetail(paymentId);
    }

    public PaymentDetailResponse cancelPayment(UUID paymentId, String reason, ActorContext actor) {
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        String effectiveReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Cancelled pending payment";
        PaymentDetailResponse current = stateStore.loadPaymentDetail(paymentId);

        if (current.status() == PaymentStatus.CANCELLED) {
            return current;
        }
        if (current.status() != PaymentStatus.PENDING) {
            throw new BusinessException(ErrorCode.CONFLICT, "Only PENDING payments can be cancelled (current=" + current.status() + ")");
        }

        // Lost-response safety: check whether provider actually settled any active auth/capture attempt before cancelling!
        for (var att : current.attempts()) {
            if ((att.operationType() == PaymentAttemptType.AUTHORIZE || att.operationType() == PaymentAttemptType.AUTHORIZE_AND_CAPTURE)
                    && att.attemptCount() > 0) {
                Optional<ProviderResult> settled = providerPort.lookupTransaction(att.providerRequestKey());
                if (settled.isPresent()) {
                    throw new BusinessException(
                            ErrorCode.CONFLICT,
                            "Payment already settled at provider (" + settled.get().providerTransactionRef() + "); run reconciliation or void/refund instead"
                    );
                }
            }
        }

        stateStore.recordCancelSucceeded(paymentId, effectiveReason, actor, correlationId);
        try {
            orderClient.notifyPaymentReleased(current.orderId(), paymentId, "CANCELLED", effectiveReason, actor.userId(), actor.email());
        } catch (OrderClientException ex) {
            log.warn("Order lock release skipped on cancelPayment [paymentId={}]: {}", paymentId, ex.getMessage());
        }
        return stateStore.loadPaymentDetail(paymentId);
    }

    public PaymentDetailResponse voidPayment(UUID paymentId, String reason, ActorContext actor) {
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        String effectiveReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Authorization voided";
        PaymentDetailResponse current = stateStore.loadPaymentDetail(paymentId);
        if (current.status() == PaymentStatus.VOIDED) {
            return current;
        }
        if (current.status() != PaymentStatus.AUTHORIZED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Only AUTHORIZED payments can be voided (current=" + current.status() + ")");
        }

        String voidKey = "prov-void:" + paymentId;
        ProviderResult voidRes = providerPort.voidAuthorization(voidKey, current.providerAuthorizationRef(), effectiveReason);
        stateStore.recordVoidSucceeded(paymentId, effectiveReason, voidRes, actor, correlationId);
        try {
            orderClient.notifyPaymentReleased(current.orderId(), paymentId, "VOIDED", effectiveReason, actor.userId(), actor.email());
        } catch (OrderClientException ex) {
            log.warn("Order lock release skipped on voidPayment [paymentId={}]: {}", paymentId, ex.getMessage());
        }
        return stateStore.loadPaymentDetail(paymentId);
    }

    public PaymentDetailResponse retryPayment(UUID paymentId, RetryPaymentRequest request, ActorContext actor) {
        SimulationScenario nextScenario = validateAndResolveScenario(request != null ? request.simulationScenario() : null);
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        PaymentDetailResponse current = stateStore.loadPaymentDetail(paymentId);

        if (current.status() == PaymentStatus.FAILED) {
            try {
                orderClient.lockOrderForPayment(current.orderId(), paymentId, "PENDING", actor.userId(), actor.email());
            } catch (OrderClientException ex) {
                throw new BusinessException(ex.getErrorCode(), ex.getMessage());
            }
            SimulationScenario scenarioToUse = nextScenario != null ? nextScenario : SimulationScenario.SUCCESS;
            UUID attemptId = stateStore.prepareFailedPaymentRetry(
                    paymentId, scenarioToUse, paymentProperties.getIntentMaxAttempts(), actor, correlationId
            );
            executeAuthorizeOrCaptureAttempt(paymentId, attemptId, true, scenarioToUse, actor, correlationId);
            return stateStore.loadPaymentDetail(paymentId);
        }

        if (current.status() == PaymentStatus.PENDING) {
            PaymentAttempt recoverable = attemptRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId).stream()
                    .filter(a -> (a.getOperationType() == PaymentAttemptType.AUTHORIZE || a.getOperationType() == PaymentAttemptType.AUTHORIZE_AND_CAPTURE || a.getOperationType() == PaymentAttemptType.CAPTURE)
                            && (a.getStatus() == PaymentAttemptStatus.PENDING
                            || a.getStatus() == PaymentAttemptStatus.FAILED_RETRYABLE
                            || a.getStatus() == PaymentAttemptStatus.IN_PROGRESS))
                    .reduce((first, second) -> second)
                    .orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT, "No recoverable payment attempt found"));
            boolean cap = recoverable.getOperationType() != PaymentAttemptType.AUTHORIZE;
            if (recoverable.getOperationType() == PaymentAttemptType.CAPTURE) {
                executeCaptureOnlyAttempt(paymentId, recoverable.getId(), nextScenario, actor, correlationId);
            } else {
                executeAuthorizeOrCaptureAttempt(paymentId, recoverable.getId(), cap, nextScenario, actor, correlationId);
            }
            return stateStore.loadPaymentDetail(paymentId);
        }

        if (current.orderSyncStatus() == PaymentOrderSyncStatus.CONFIRM_PENDING
                || current.orderSyncStatus() == PaymentOrderSyncStatus.SYNC_FAILED) {
            PaymentAttempt confirmAttempt = attemptRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId).stream()
                    .filter(a -> a.getOperationType() == PaymentAttemptType.ORDER_CONFIRM
                            && a.getStatus() != PaymentAttemptStatus.SUCCEEDED
                            && a.getStatus() != PaymentAttemptStatus.COMPENSATED)
                    .findFirst()
                    .orElse(null);
            if (confirmAttempt != null) {
                driveOrderConfirmationAndCompensation(paymentId, confirmAttempt.getId(), actor, correlationId);
            }
            return stateStore.loadPaymentDetail(paymentId);
        }

        if (current.orderSyncStatus() == PaymentOrderSyncStatus.COMPENSATION_PENDING) {
            PaymentAttempt compAttempt = attemptRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId).stream()
                    .filter(a -> a.getOperationType() == PaymentAttemptType.COMPENSATING_REFUND
                            && a.getStatus() != PaymentAttemptStatus.COMPENSATED
                            && a.getStatus() != PaymentAttemptStatus.SUCCEEDED)
                    .findFirst()
                    .orElse(null);
            if (compAttempt != null) {
                executeCompensatingRefundAttempt(
                        paymentId, compAttempt.getRefundId(), compAttempt.getId(), false,
                        current.failureReason(), actor, correlationId
                );
            }
            return stateStore.loadPaymentDetail(paymentId);
        }

        throw new BusinessException(ErrorCode.CONFLICT, "Payment cannot be retried in current state (" + current.status() + ")");
    }

    public RefundResponse refundPayment(UUID paymentId, CreateRefundRequest request, ActorContext actor) {
        SimulationScenario scenario = validateAndResolveScenario(request.simulationScenario());
        rejectSensitivePaymentMaterial(request.reason(), request.idempotencyKey());
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        String idemKey = request.idempotencyKey().trim();
        BigDecimal normalizedAmt = request.amount().setScale(4, RoundingMode.HALF_UP);
        String reqHash = PaymentMappers.sha256Hex(paymentId + "|" + normalizedAmt + "|" + request.reason().trim());

        RefundPrepResult prep;
        try {
            prep = stateStore.reserveRefundBudgetAndCreateAttempt(
                    paymentId, idemKey, reqHash, normalizedAmt, request.reason(),
                    scenario, paymentProperties.getIntentMaxAttempts(), actor, correlationId
            );
        } catch (DataIntegrityViolationException ex) {
            PaymentIdempotencyKey winner = stateStore.findIdempotencyKey(idemKey).orElseThrow(() -> ex);
            if (!winner.getRequestHash().equals(reqHash)) {
                throw new BusinessException(ErrorCode.CONFLICT, "Refund idempotency key already used with different payload");
            }
            return stateStore.loadRefund(winner.getRefundId());
        }

        if (prep.idempotentHit()) {
            return stateStore.loadRefund(prep.refundId());
        }

        executeRefundAttempt(
                paymentId, prep.refundId(), prep.attemptId(),
                prep.captureRef(), prep.amount(), prep.currency(),
                scenario, false, false, request.reason().trim(), actor, correlationId
        );

        return stateStore.loadRefund(prep.refundId());
    }

    public PaymentDetailResponse compensatePaymentInternal(UUID paymentId, CompensatePaymentRequest request) {
        String correlationId = MDC.get(CorrelationConstants.CORRELATION_ID_MDC_KEY);
        String reason = request != null && request.reason() != null
                ? request.reason() : "Compensating refund requested by Order Service";
        boolean expired = request != null && request.expiredDuringConfirmation();
        CompensationPrepResult prep = stateStore.prepareCompensatingRefund(
                paymentId, null, expired, reason,
                paymentProperties.getIntentMaxAttempts(), RECONCILER_ACTOR, correlationId
        );
        if (prep.refundId() != null && prep.refundAttemptId() != null) {
            executeCompensatingRefundAttempt(
                    paymentId, prep.refundId(), prep.refundAttemptId(), expired, reason, RECONCILER_ACTOR, correlationId
            );
        }
        return stateStore.loadPaymentDetail(paymentId);
    }

    public PaymentReconciliationResponse reconcilePendingPayments() {
        Instant now = Instant.now();
        int attemptsProcessed = 0;
        int orderSyncsProcessed = 0;

        List<UUID> dueAttempts = attemptRepository.findDueAttemptIds(now, PageRequest.of(0, 50));
        for (UUID attemptId : dueAttempts) {
            PaymentAttempt att = attemptRepository.findById(attemptId).orElse(null);
            if (att == null) {
                continue;
            }
            UUID paymentId = att.getPayment().getId();
            String corrId = att.getCorrelationId();
            switch (att.getOperationType()) {
                case AUTHORIZE -> {
                    executeAuthorizeOrCaptureAttempt(paymentId, attemptId, false, null, RECONCILER_ACTOR, corrId);
                    attemptsProcessed++;
                }
                case AUTHORIZE_AND_CAPTURE -> {
                    executeAuthorizeOrCaptureAttempt(paymentId, attemptId, true, null, RECONCILER_ACTOR, corrId);
                    attemptsProcessed++;
                }
                case CAPTURE -> {
                    executeCaptureOnlyAttempt(paymentId, attemptId, null, RECONCILER_ACTOR, corrId);
                    attemptsProcessed++;
                }
                case REFUND -> {
                    if (att.getRefundId() != null) {
                        Refund r = refundRepository.findById(att.getRefundId()).orElse(null);
                        if (r != null && r.getStatus() != RefundStatus.SUCCEEDED && r.getStatus() != RefundStatus.FAILED) {
                            Payment p = paymentRepository.findById(paymentId).orElse(null);
                            if (p != null) {
                                executeRefundAttempt(
                                        paymentId, r.getId(), attemptId,
                                        p.getProviderCaptureRef(), r.getAmount(), r.getCurrency(),
                                        null, r.getRefundType() == RefundType.COMPENSATION,
                                        r.getReason().contains("[INVENTORY_EXPIRED]"),
                                        r.getReason(), RECONCILER_ACTOR, corrId
                                );
                                attemptsProcessed++;
                            }
                        }
                    }
                }
                case ORDER_CONFIRM -> {
                    driveOrderConfirmationAndCompensation(paymentId, attemptId, RECONCILER_ACTOR, corrId);
                    orderSyncsProcessed++;
                }
                case COMPENSATING_REFUND -> {
                    Payment p = paymentRepository.findById(paymentId).orElse(null);
                    boolean expired = p != null && p.getFailureReason() != null && p.getFailureReason().toLowerCase().contains("expired");
                    executeCompensatingRefundAttempt(
                            paymentId, att.getRefundId(), attemptId, expired,
                            p != null ? p.getFailureReason() : "Compensation recovery",
                            RECONCILER_ACTOR, corrId
                    );
                    attemptsProcessed++;
                }
                default -> {
                }
            }
        }

        List<UUID> syncPendingPaymentIds = paymentRepository.findOrderSyncPendingPaymentIds(PageRequest.of(0, 50));
        for (UUID paymentId : syncPendingPaymentIds) {
            Payment p = paymentRepository.findById(paymentId).orElse(null);
            if (p == null) continue;
            if (p.getStatus() == PaymentStatus.CAPTURED && p.getOrderSyncStatus() != PaymentOrderSyncStatus.SYNCHRONIZED
                    && p.getOrderSyncStatus() != PaymentOrderSyncStatus.COMPENSATION_PENDING
                    && p.getOrderSyncStatus() != PaymentOrderSyncStatus.COMPENSATED) {
                Optional<PaymentAttempt> confirmAtt = attemptRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId).stream()
                        .filter(a -> a.getOperationType() == PaymentAttemptType.ORDER_CONFIRM
                                && a.getStatus() != PaymentAttemptStatus.SUCCEEDED
                                && a.getStatus() != PaymentAttemptStatus.COMPENSATED)
                        .findFirst();
                if (confirmAtt.isPresent()) {
                    driveOrderConfirmationAndCompensation(paymentId, confirmAtt.get().getId(), RECONCILER_ACTOR, p.getCorrelationId());
                    orderSyncsProcessed++;
                }
            } else if (p.getStatus() == PaymentStatus.REFUNDED && p.getOrderSyncStatus() == PaymentOrderSyncStatus.COMPENSATION_PENDING) {
                boolean expired = p.getFailureReason() != null && p.getFailureReason().toLowerCase().contains("expired");
                try {
                    orderClient.notifyOrderCompensated(
                            p.getOrderId(), p.getId(), p.getRefundedAmount(), expired,
                            p.getFailureReason(), RECONCILER_ACTOR.userId(), RECONCILER_ACTOR.email()
                    );
                    Payment locked = paymentRepository.findById(paymentId).orElse(null);
                    if (locked != null) {
                        locked.updateOrderSyncStatus(PaymentOrderSyncStatus.COMPENSATED, null);
                        paymentRepository.save(locked);
                    }
                    orderSyncsProcessed++;
                } catch (OrderClientException ex) {
                    log.debug("Deferred order compensation notification for payment {}: {}", paymentId, ex.getMessage());
                }
            }
        }

        return new PaymentReconciliationResponse(attemptsProcessed, orderSyncsProcessed, now);
    }

    public PaymentDetailResponse getPayment(UUID paymentId) {
        return stateStore.loadPaymentDetail(paymentId);
    }

    public PaymentDetailResponse getLatestPaymentByOrder(UUID orderId) {
        return stateStore.loadLatestByOrderId(orderId);
    }

    public PageResponse<PaymentSummaryItem> listPayments(
            PaymentStatus status,
            PaymentOrderSyncStatus syncStatus,
            UUID orderId,
            String search,
            boolean failedOnly,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        Pageable pageable = PaymentMappers.buildPageable(page, size, sortBy, sortDir, PAYMENT_SORT_FIELDS, "createdAt");
        Page<Payment> result = paymentRepository.search(
                status, syncStatus, orderId, PaymentMappers.normalizeSearch(search), failedOnly, pageable
        );
        return PaymentMappers.toPage(result, PaymentMappers::toSummary);
    }

    public PageResponse<PaymentTransactionResponse> listTransactions(
            UUID paymentId,
            UUID orderId,
            PaymentTransactionType type,
            com.orderflow.payment.domain.PaymentTransactionStatus status,
            String search,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        Pageable pageable = PaymentMappers.buildPageable(page, size, sortBy, sortDir, TX_SORT_FIELDS, "occurredAt");
        Page<PaymentTransaction> result = transactionRepository.search(
                paymentId, orderId, type, status, PaymentMappers.normalizeSearch(search), pageable
        );
        return PaymentMappers.toPage(result, PaymentMappers::toTransaction);
    }

    public PageResponse<RefundResponse> listRefunds(
            UUID paymentId,
            UUID orderId,
            RefundStatus status,
            RefundType refundType,
            String search,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        Pageable pageable = PaymentMappers.buildPageable(page, size, sortBy, sortDir, REFUND_SORT_FIELDS, "createdAt");
        Page<Refund> result = refundRepository.search(
                paymentId, orderId, status, refundType, PaymentMappers.normalizeSearch(search), pageable
        );
        return PaymentMappers.toPage(result, PaymentMappers::toRefund);
    }

    public PaymentMetricsSummaryResponse getSummary() {
        long total = paymentRepository.count();
        long pending = paymentRepository.countByStatus(PaymentStatus.PENDING);
        long authorized = paymentRepository.countByStatus(PaymentStatus.AUTHORIZED);
        long captured = paymentRepository.countByStatus(PaymentStatus.CAPTURED);
        long failed = paymentRepository.countByStatus(PaymentStatus.FAILED);
        long partialRef = paymentRepository.countByStatus(PaymentStatus.PARTIALLY_REFUNDED);
        long refunded = paymentRepository.countByStatus(PaymentStatus.REFUNDED);
        long voidOrCancel = paymentRepository.countByStatus(PaymentStatus.VOIDED) + paymentRepository.countByStatus(PaymentStatus.CANCELLED);
        long totalRefundCount = refundRepository.count();
        long recoverable = attemptRepository.countByStatusIn(List.of(
                PaymentAttemptStatus.PENDING, PaymentAttemptStatus.IN_PROGRESS, PaymentAttemptStatus.FAILED_RETRYABLE
        ));

        BigDecimal totalCaptured = zeroIfNull(paymentRepository.sumCapturedAmount());
        BigDecimal totalRefunded = zeroIfNull(paymentRepository.sumRefundedAmount());
        BigDecimal netCaptured = totalCaptured.subtract(totalRefunded).setScale(4, RoundingMode.HALF_UP);
        BigDecimal pendingOrAuthAmt = zeroIfNull(paymentRepository.sumPendingOrAuthorizedAmount());

        return new PaymentMetricsSummaryResponse(
                total, pending, authorized, captured, failed, partialRef, refunded, voidOrCancel,
                totalRefundCount, recoverable, totalCaptured, totalRefunded, netCaptured, pendingOrAuthAmt
        );
    }

    private void executeAuthorizeOrCaptureAttempt(
            UUID paymentId,
            UUID attemptId,
            boolean captureImmediately,
            SimulationScenario overrideScenario,
            ActorContext actor,
            String correlationId
    ) {
        Payment payment = paymentRepository.findById(paymentId).orElse(null);
        PaymentAttempt attempt = attemptRepository.findById(attemptId).orElse(null);
        if (payment == null || attempt == null
                || attempt.getStatus() == PaymentAttemptStatus.SUCCEEDED
                || attempt.getStatus() == PaymentAttemptStatus.FAILED_TERMINAL
                || payment.getStatus().isTerminal() || payment.getStatus().isRefundable()) {
            return;
        }

        SimulationScenario scenario = overrideScenario != null ? overrideScenario : attempt.getSimulationScenario();
        int maxSync = Math.max(1, paymentProperties.getSyncMaxAttempts());
        PaymentTransactionType txType = captureImmediately ? PaymentTransactionType.CAPTURE : PaymentTransactionType.AUTHORIZATION;

        for (int s = 0; s < maxSync; s++) {
            attempt = attemptRepository.findById(attemptId).orElse(null);
            if (attempt == null || attempt.getAttemptCount() >= attempt.getMaxAttempts()) {
                break;
            }

            if (attempt.getAttemptCount() > 0) {
                Optional<ProviderResult> recovered = providerPort.lookupTransaction(attempt.getProviderRequestKey());
                if (recovered.isPresent()) {
                    handleProviderSuccess(paymentId, attemptId, captureImmediately, recovered.get(), actor, correlationId);
                    return;
                }
            }

            PaymentAttempt locked = stateStore.markAttemptInProgress(attemptId, Instant.now().plusSeconds(30));
            try {
                ProviderResult res = captureImmediately
                        ? providerPort.capture(locked.getProviderRequestKey(), null, payment.getAmount(), payment.getCurrency(), scenario, locked.getAttemptCount())
                        : providerPort.authorize(locked.getProviderRequestKey(), payment.getOrderId(), payment.getAmount(), payment.getCurrency(), payment.getPaymentTokenRef(), scenario, locked.getAttemptCount());
                handleProviderSuccess(paymentId, attemptId, captureImmediately, res, actor, correlationId);
                return;
            } catch (PaymentProviderException ex) {
                if (!ex.isRetryable()) {
                    stateStore.recordPaymentProviderTerminalFailure(
                            paymentId, attemptId, txType, ex.getResponseCode(), ex.getResponseCode(), ex.getMessage(), actor, correlationId
                    );
                    safeNotifyOrderFailed(payment.getOrderId(), paymentId, ex.getMessage(), actor);
                    return;
                }
                boolean exhausted = stateStore.recordAttemptRetryableFailure(
                        attemptId, ex.getResponseCode(), ex.getResponseCode(), ex.getMessage(),
                        paymentProperties.getIntentRetryBackoffSeconds()
                );
                if (exhausted) {
                    stateStore.recordPaymentProviderTerminalFailure(
                            paymentId, attemptId, txType, ex.getResponseCode(), ex.getResponseCode(),
                            "Provider retries exhausted: " + ex.getMessage(), actor, correlationId
                    );
                    safeNotifyOrderFailed(payment.getOrderId(), paymentId, "Provider unavailable after retries: " + ex.getMessage(), actor);
                    return;
                }
                if (s + 1 < maxSync) {
                    sleepQuietly(paymentProperties.getSyncRetryDelayMs() * (s + 1L));
                }
            }
        }
    }

    private void executeCaptureOnlyAttempt(
            UUID paymentId,
            UUID attemptId,
            SimulationScenario overrideScenario,
            ActorContext actor,
            String correlationId
    ) {
        Payment payment = paymentRepository.findById(paymentId).orElse(null);
        PaymentAttempt attempt = attemptRepository.findById(attemptId).orElse(null);
        if (payment == null || attempt == null || attempt.getStatus() == PaymentAttemptStatus.SUCCEEDED) {
            return;
        }
        SimulationScenario scenario = overrideScenario != null ? overrideScenario : attempt.getSimulationScenario();
        int maxSync = Math.max(1, paymentProperties.getSyncMaxAttempts());

        for (int s = 0; s < maxSync; s++) {
            attempt = attemptRepository.findById(attemptId).orElse(null);
            if (attempt == null || attempt.getAttemptCount() >= attempt.getMaxAttempts()) {
                return;
            }
            if (attempt.getAttemptCount() > 0) {
                Optional<ProviderResult> recovered = providerPort.lookupTransaction(attempt.getProviderRequestKey());
                if (recovered.isPresent()) {
                    UUID confirmAttId = stateStore.recordAuthorizeAndCaptureSucceeded(paymentId, attemptId, recovered.get(), actor, correlationId);
                    driveOrderConfirmationAndCompensation(paymentId, confirmAttId, actor, correlationId);
                    return;
                }
            }
            PaymentAttempt locked = stateStore.markAttemptInProgress(attemptId, Instant.now().plusSeconds(30));
            try {
                ProviderResult res = providerPort.capture(
                        locked.getProviderRequestKey(), payment.getProviderAuthorizationRef(),
                        payment.getAmount(), payment.getCurrency(), scenario, locked.getAttemptCount()
                );
                UUID confirmAttId = stateStore.recordAuthorizeAndCaptureSucceeded(paymentId, attemptId, res, actor, correlationId);
                driveOrderConfirmationAndCompensation(paymentId, confirmAttId, actor, correlationId);
                return;
            } catch (PaymentProviderException ex) {
                if (!ex.isRetryable()) {
                    stateStore.recordPaymentProviderTerminalFailure(
                            paymentId, attemptId, PaymentTransactionType.CAPTURE,
                            ex.getResponseCode(), ex.getResponseCode(), ex.getMessage(), actor, correlationId
                    );
                    safeNotifyOrderFailed(payment.getOrderId(), paymentId, ex.getMessage(), actor);
                    return;
                }
                boolean exhausted = stateStore.recordAttemptRetryableFailure(
                        attemptId, ex.getResponseCode(), ex.getResponseCode(), ex.getMessage(),
                        paymentProperties.getIntentRetryBackoffSeconds()
                );
                if (exhausted) {
                    stateStore.recordPaymentProviderTerminalFailure(
                            paymentId, attemptId, PaymentTransactionType.CAPTURE,
                            ex.getResponseCode(), ex.getResponseCode(),
                            "Capture retries exhausted: " + ex.getMessage(), actor, correlationId
                    );
                    safeNotifyOrderFailed(payment.getOrderId(), paymentId, "Capture retries exhausted: " + ex.getMessage(), actor);
                    return;
                }
                if (s + 1 < maxSync) {
                    sleepQuietly(paymentProperties.getSyncRetryDelayMs() * (s + 1L));
                }
            }
        }
    }

    private void handleProviderSuccess(
            UUID paymentId,
            UUID attemptId,
            boolean captureImmediately,
            ProviderResult res,
            ActorContext actor,
            String correlationId
    ) {
        if (captureImmediately) {
            UUID confirmAttemptId = stateStore.recordAuthorizeAndCaptureSucceeded(paymentId, attemptId, res, actor, correlationId);
            driveOrderConfirmationAndCompensation(paymentId, confirmAttemptId, actor, correlationId);
        } else {
            stateStore.recordAuthorizeSucceeded(paymentId, attemptId, res, actor, correlationId);
            Payment p = paymentRepository.findById(paymentId).orElseThrow();
            try {
                orderClient.notifyPaymentAuthorized(p.getOrderId(), p.getId(), "Payment authorized (" + res.providerTransactionRef() + ")", actor.userId(), actor.email());
            } catch (OrderClientException ex) {
                log.warn("Order authorization sync delayed [paymentId={}]: {}", paymentId, ex.getMessage());
            }
        }
    }

    private void driveOrderConfirmationAndCompensation(UUID paymentId, UUID confirmAttemptId, ActorContext actor, String correlationId) {
        Payment p = paymentRepository.findById(paymentId).orElse(null);
        if (p == null) return;
        if (paymentProperties.isAsyncConfirmationEnabled()) {
            stateStore.recordOrderConfirmSucceeded(paymentId, confirmAttemptId, "Delegated to asynchronous Order Saga via payment.captured outbox event");
            return;
        }
        stateStore.markAttemptInProgress(confirmAttemptId, Instant.now().plusSeconds(30));

        try {
            OrderCaptureConfirmResult res = orderClient.confirmOrderAfterCapture(
                    p.getOrderId(), p.getId(), p.getCapturedAmount(), p.getCurrency(),
                    p.getProviderCaptureRef(), actor.userId(), actor.email()
            );
            if ("CONFIRMED".equalsIgnoreCase(res.outcome())) {
                stateStore.recordOrderConfirmSucceeded(paymentId, confirmAttemptId, "Order and inventory reservations confirmed");
                return;
            }
            if ("RETRY_PENDING".equalsIgnoreCase(res.outcome())) {
                stateStore.markOrderConfirmRetryPending(
                        paymentId, confirmAttemptId, "ORDER_CONFIRM_PENDING",
                        res.reason() != null ? res.reason() : "Inventory confirmation awaiting recovery retry",
                        paymentProperties.getIntentRetryBackoffSeconds()
                );
                return;
            }
            if ("COMPENSATION_REQUIRED".equalsIgnoreCase(res.outcome())) {
                CompensationPrepResult prep = stateStore.prepareCompensatingRefund(
                        paymentId, confirmAttemptId, res.expiredDuringConfirmation(),
                        res.reason(), paymentProperties.getIntentMaxAttempts(), actor, correlationId
                );
                if (prep.refundId() != null && prep.refundAttemptId() != null) {
                    executeCompensatingRefundAttempt(
                            paymentId, prep.refundId(), prep.refundAttemptId(),
                            res.expiredDuringConfirmation(), res.reason(), actor, correlationId
                    );
                }
            }
        } catch (OrderClientException ex) {
            if (!ex.isRetryable()) {
                CompensationPrepResult prep = stateStore.prepareCompensatingRefund(
                        paymentId, confirmAttemptId, false, ex.getMessage(),
                        paymentProperties.getIntentMaxAttempts(), actor, correlationId
                );
                if (prep.refundId() != null && prep.refundAttemptId() != null) {
                    executeCompensatingRefundAttempt(
                            paymentId, prep.refundId(), prep.refundAttemptId(),
                            false, ex.getMessage(), actor, correlationId
                    );
                }
                return;
            }
            stateStore.markOrderConfirmRetryPending(
                    paymentId, confirmAttemptId, ex.getErrorCode().name(), ex.getMessage(),
                    paymentProperties.getIntentRetryBackoffSeconds()
            );
        }
    }

    private void executeCompensatingRefundAttempt(
            UUID paymentId,
            UUID refundId,
            UUID refundAttemptId,
            boolean expiredDuringConfirm,
            String reason,
            ActorContext actor,
            String correlationId
    ) {
        Payment p = paymentRepository.findById(paymentId).orElse(null);
        Refund r = refundRepository.findById(refundId).orElse(null);
        if (p == null || r == null) return;
        executeRefundAttempt(
                paymentId, refundId, refundAttemptId,
                p.getProviderCaptureRef(), r.getAmount(), r.getCurrency(),
                SimulationScenario.SUCCESS, true, expiredDuringConfirm, reason, actor, correlationId
        );
    }

    private void executeRefundAttempt(
            UUID paymentId,
            UUID refundId,
            UUID attemptId,
            String captureRef,
            BigDecimal amount,
            String currency,
            SimulationScenario overrideScenario,
            boolean compensation,
            boolean expiredDuringConfirm,
            String reason,
            ActorContext actor,
            String correlationId
    ) {
        int maxSync = Math.max(1, paymentProperties.getSyncMaxAttempts());
        for (int s = 0; s < maxSync; s++) {
            PaymentAttempt attempt = attemptRepository.findById(attemptId).orElse(null);
            if (attempt == null || attempt.getAttemptCount() >= attempt.getMaxAttempts()) {
                return;
            }
            SimulationScenario scenario = overrideScenario != null ? overrideScenario : attempt.getSimulationScenario();
            if (attempt.getAttemptCount() > 0) {
                Optional<ProviderResult> recovered = providerPort.lookupTransaction(attempt.getProviderRequestKey());
                if (recovered.isPresent()) {
                    Payment updated = stateStore.recordRefundSucceeded(paymentId, refundId, attemptId, recovered.get(), compensation, actor, correlationId);
                    notifyOrderAfterRefund(updated, compensation, expiredDuringConfirm, reason, actor);
                    return;
                }
            }
            PaymentAttempt locked = stateStore.markAttemptInProgress(attemptId, Instant.now().plusSeconds(30));
            try {
                ProviderResult res = providerPort.refund(
                        locked.getProviderRequestKey(), captureRef, amount, currency, scenario, locked.getAttemptCount()
                );
                Payment updated = stateStore.recordRefundSucceeded(paymentId, refundId, attemptId, res, compensation, actor, correlationId);
                notifyOrderAfterRefund(updated, compensation, expiredDuringConfirm, reason, actor);
                return;
            } catch (PaymentProviderException ex) {
                if (!ex.isRetryable()) {
                    stateStore.recordRefundTerminalFailure(
                            paymentId, refundId, attemptId, ex.getResponseCode(), ex.getResponseCode(), ex.getMessage(), actor, correlationId
                    );
                    if (!compensation) {
                        throw new BusinessException(ErrorCode.PAYMENT_FAILED, ex.getMessage());
                    }
                    return;
                }
                boolean exhausted = stateStore.recordAttemptRetryableFailure(
                        attemptId, ex.getResponseCode(), ex.getResponseCode(), ex.getMessage(),
                        paymentProperties.getIntentRetryBackoffSeconds()
                );
                if (exhausted) {
                    stateStore.recordRefundTerminalFailure(
                            paymentId, refundId, attemptId, ex.getResponseCode(), ex.getResponseCode(),
                            "Refund retries exhausted: " + ex.getMessage(), actor, correlationId
                    );
                    return;
                }
                if (s + 1 < maxSync) {
                    sleepQuietly(paymentProperties.getSyncRetryDelayMs() * (s + 1L));
                }
            }
        }
    }

    private void notifyOrderAfterRefund(
            Payment updated,
            boolean compensation,
            boolean expiredDuringConfirm,
            String reason,
            ActorContext actor
    ) {
        try {
            if (compensation) {
                orderClient.notifyOrderCompensated(
                        updated.getOrderId(), updated.getId(), updated.getRefundedAmount(),
                        expiredDuringConfirm, reason, actor.userId(), actor.email()
                );
            } else {
                orderClient.syncConfirmedOrderRefund(
                        updated.getOrderId(), updated.getId(), updated.getStatus().name(),
                        updated.getRefundedAmount(), reason, actor.userId(), actor.email()
                );
            }
        } catch (OrderClientException ex) {
            log.warn("Order refund notification deferred for payment {}: {}", updated.getId(), ex.getMessage());
        }
    }

    private void safeNotifyOrderFailed(UUID orderId, UUID paymentId, String reason, ActorContext actor) {
        try {
            orderClient.notifyPaymentFailed(orderId, paymentId, reason, actor.userId(), actor.email());
        } catch (OrderClientException ex) {
            log.warn("Order failure notification deferred [orderId={}, paymentId={}]: {}", orderId, paymentId, ex.getMessage());
        }
    }

    private SimulationScenario validateAndResolveScenario(SimulationScenario requested) {
        if (requested == null || requested == SimulationScenario.SUCCESS) {
            return SimulationScenario.SUCCESS;
        }
        if (!paymentProperties.getSimulation().isControlsEnabled()) {
            throw new BusinessException(
                    ErrorCode.FORBIDDEN,
                    "Payment simulation scenario overrides are disabled outside authorized development and test environments"
            );
        }
        return requested;
    }

    private static void rejectSensitivePaymentMaterial(String... values) {
        for (String val : values) {
            if (val == null || val.isBlank()) {
                continue;
            }
            if (PAN_LIKE_PATTERN.matcher(val).find() || CVV_KEYWORD_PATTERN.matcher(val).matches()) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        "Real card numbers, CVVs, or banking credentials are strictly prohibited; supply non-sensitive simulation tokens only"
                );
            }
        }
    }

    private static BigDecimal zeroIfNull(BigDecimal v) {
        return v != null ? v.setScale(4, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) return;
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
