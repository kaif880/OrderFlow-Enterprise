package com.orderflow.payment.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.events.EventTypes;
import com.orderflow.common.contract.events.MessagingTopology;
import com.orderflow.common.contract.events.OrderFlowEventEnvelope;
import com.orderflow.common.contract.events.SagaEventPayloads.PaymentEventPayload;
import com.orderflow.common.messaging.OutboxEventRecorder;
import com.orderflow.payment.client.OrderClient.OrderPaymentContext;
import com.orderflow.payment.domain.Payment;
import com.orderflow.payment.domain.PaymentAttempt;
import com.orderflow.payment.domain.PaymentAttemptStatus;
import com.orderflow.payment.domain.PaymentAttemptType;
import com.orderflow.payment.domain.PaymentIdempotencyKey;
import com.orderflow.payment.domain.PaymentIdempotencyScope;
import com.orderflow.payment.domain.PaymentOrderSyncStatus;
import com.orderflow.payment.domain.PaymentStatus;
import com.orderflow.payment.domain.PaymentStatusHistory;
import com.orderflow.payment.domain.PaymentTransaction;
import com.orderflow.payment.domain.PaymentTransactionStatus;
import com.orderflow.payment.domain.PaymentTransactionType;
import com.orderflow.payment.domain.Refund;
import com.orderflow.payment.domain.RefundStatus;
import com.orderflow.payment.domain.RefundType;
import com.orderflow.payment.domain.SimulationScenario;
import com.orderflow.payment.dto.PaymentDtos.ActorContext;
import com.orderflow.payment.dto.PaymentDtos.PaymentDetailResponse;
import com.orderflow.payment.dto.PaymentDtos.RefundResponse;
import com.orderflow.payment.provider.PaymentProviderPort.ProviderResult;
import com.orderflow.payment.repository.PaymentAttemptRepository;
import com.orderflow.payment.repository.PaymentIdempotencyKeyRepository;
import com.orderflow.payment.repository.PaymentRepository;
import com.orderflow.payment.repository.PaymentStatusHistoryRepository;
import com.orderflow.payment.repository.PaymentTransactionRepository;
import com.orderflow.payment.repository.RefundRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Short-lived local transactional state store for Payment Service.
 * Remote HTTP calls and simulated gateway operations are never executed inside DB locks or transactions.
 */
@Component
public class PaymentStateStore {

    private static final DateTimeFormatter NUM_DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final PaymentRepository paymentRepository;
    private final PaymentAttemptRepository attemptRepository;
    private final PaymentTransactionRepository transactionRepository;
    private final RefundRepository refundRepository;
    private final PaymentIdempotencyKeyRepository idempotencyKeyRepository;
    private final PaymentStatusHistoryRepository historyRepository;

    @Autowired(required = false)
    private OutboxEventRecorder outboxRecorder;

    public PaymentStateStore(
            PaymentRepository paymentRepository,
            PaymentAttemptRepository attemptRepository,
            PaymentTransactionRepository transactionRepository,
            RefundRepository refundRepository,
            PaymentIdempotencyKeyRepository idempotencyKeyRepository,
            PaymentStatusHistoryRepository historyRepository
    ) {
        this.paymentRepository = paymentRepository;
        this.attemptRepository = attemptRepository;
        this.transactionRepository = transactionRepository;
        this.refundRepository = refundRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.historyRepository = historyRepository;
    }

    @Transactional(readOnly = true)
    public Optional<PaymentIdempotencyKey> findIdempotencyKey(String key) {
        return idempotencyKeyRepository.findByIdempotencyKey(key);
    }

    @Transactional(readOnly = true)
    public PaymentDetailResponse loadPaymentDetail(UUID paymentId) {
        Payment p = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        return PaymentMappers.toDetail(
                p,
                attemptRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId),
                transactionRepository.findByPaymentIdOrderByOccurredAtDesc(paymentId),
                refundRepository.findByPaymentIdOrderByCreatedAtDesc(paymentId),
                historyRepository.findByPaymentIdOrderByOccurredAtAsc(paymentId)
        );
    }

    @Transactional(readOnly = true)
    public RefundResponse loadRefund(UUID refundId) {
        Refund r = refundRepository.findWithPaymentById(refundId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Refund not found"));
        return PaymentMappers.toRefund(r);
    }

    @Transactional(readOnly = true)
    public PaymentDetailResponse loadLatestByOrderId(UUID orderId) {
        Payment p = paymentRepository.findFirstByOrderIdOrderByCreatedAtDesc(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "No payment found for order " + orderId));
        return loadPaymentDetail(p.getId());
    }

    public record CreatedPaymentWithAttempt(UUID paymentId, UUID attemptId, String providerRequestKey) {
    }

    @Transactional
    public CreatedPaymentWithAttempt persistNewPaymentWithAttempt(
            UUID preAssignedPaymentId,
            OrderPaymentContext orderContext,
            String idempotencyKey,
            String requestHash,
            String paymentMethodLabel,
            String paymentTokenRef,
            boolean captureImmediately,
            SimulationScenario scenario,
            int maxAttempts,
            ActorContext actor,
            String correlationId
    ) {
        Optional<Payment> activeExisting = paymentRepository.findFirstByOrderIdAndStatusIn(
                orderContext.orderId(),
                List.of(PaymentStatus.PENDING, PaymentStatus.AUTHORIZED, PaymentStatus.CAPTURED, PaymentStatus.PARTIALLY_REFUNDED)
        );
        if (activeExisting.isPresent()) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Order already has an active or settled payment (" + activeExisting.get().getPaymentNumber() + ", status=" + activeExisting.get().getStatus() + ")"
            );
        }

        UUID paymentId = preAssignedPaymentId != null ? preAssignedPaymentId : UUID.randomUUID();
        String paymentNumber = "PAY-" + NUM_DATE.format(Instant.now()) + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);

        Payment payment = new Payment(
                paymentId,
                paymentNumber,
                orderContext.orderId(),
                orderContext.orderNumber(),
                orderContext.customerId(),
                orderContext.customerCode(),
                orderContext.customerEmail(),
                orderContext.currency(),
                orderContext.totalAmount(),
                paymentMethodLabel,
                paymentTokenRef,
                scenario,
                actor.userId(),
                actor.email(),
                correlationId
        );
        paymentRepository.save(payment);
        historyRepository.save(new PaymentStatusHistory(
                payment, null, PaymentStatus.PENDING,
                "Payment initialized from authoritative order total (" + orderContext.totalAmount() + " " + orderContext.currency() + ")",
                actor.userId(), actor.email(), correlationId
        ));

        PaymentAttemptType attemptType = captureImmediately
                ? PaymentAttemptType.AUTHORIZE_AND_CAPTURE
                : PaymentAttemptType.AUTHORIZE;
        String attemptIdemKey = "pay:" + paymentId + ":" + attemptType.name().toLowerCase(Locale.ROOT);
        String providerKey = "prov:" + paymentId + ":" + attemptType.name().toLowerCase(Locale.ROOT);
        PaymentAttempt attempt = attemptRepository.save(new PaymentAttempt(
                payment, null, attemptType, attemptIdemKey, providerKey, scenario,
                orderContext.totalAmount(), maxAttempts, correlationId
        ));

        idempotencyKeyRepository.saveAndFlush(new PaymentIdempotencyKey(
                idempotencyKey, PaymentIdempotencyScope.CREATE_PAYMENT, requestHash,
                payment, null, actor.userId()
        ));
        return new CreatedPaymentWithAttempt(payment.getId(), attempt.getId(), providerKey);
    }

    @Transactional
    public PaymentAttempt markAttemptInProgress(UUID attemptId, Instant leaseUntil) {
        PaymentAttempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment attempt not found"));
        attempt.markInProgress(leaseUntil);
        return attemptRepository.save(attempt);
    }

    @Transactional
    public void recordAuthorizeSucceeded(UUID paymentId, UUID attemptId, ProviderResult res, ActorContext actor, String correlationId) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        PaymentAttempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment attempt not found"));
        if (p.getStatus() == PaymentStatus.AUTHORIZED || p.getStatus() == PaymentStatus.CAPTURED) {
            attempt.markSucceeded(res.responseCode(), res.providerTransactionRef());
            attemptRepository.save(attempt);
            return;
        }
        PaymentStatus prev = p.getStatus();
        p.markAuthorized(res.providerTransactionRef(), res.settledAt());
        attempt.markSucceeded(res.responseCode(), res.providerTransactionRef());
        paymentRepository.save(p);
        attemptRepository.save(attempt);

        transactionRepository.save(new PaymentTransaction(
                newTxRef("AUTH"),
                p, null,
                PaymentTransactionType.AUTHORIZATION, PaymentTransactionStatus.SUCCEEDED,
                p.getAmount(), attempt.getIdempotencyKey(), res.providerTransactionRef(),
                res.responseCode(), null, actor.userId(), actor.email(), correlationId
        ));
        historyRepository.save(new PaymentStatusHistory(
                p, prev, PaymentStatus.AUTHORIZED,
                "Simulated authorization approved (" + res.providerTransactionRef() + ")",
                actor.userId(), actor.email(), correlationId
        ));
        recordPaymentOutbox(p, EventTypes.PAYMENT_AUTHORIZED, MessagingTopology.RK_PAY_EVENT_AUTHORIZED,
                res.providerTransactionRef(), null, null, false, actor, correlationId);
    }

    @Transactional
    public UUID recordAuthorizeAndCaptureSucceeded(UUID paymentId, UUID attemptId, ProviderResult res, ActorContext actor, String correlationId) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        PaymentAttempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment attempt not found"));
        if (p.getStatus() == PaymentStatus.CAPTURED || p.getStatus().isRefundable()) {
            attempt.markSucceeded(res.responseCode(), res.providerTransactionRef());
            attemptRepository.save(attempt);
            return findOrCreateOrderConfirmAttempt(p, actor, correlationId);
        }
        PaymentStatus prev = p.getStatus();
        p.markCaptured(res.providerTransactionRef(), p.getProviderAuthorizationRef(), res.settledAt());
        attempt.markSucceeded(res.responseCode(), res.providerTransactionRef());
        paymentRepository.save(p);
        attemptRepository.save(attempt);

        transactionRepository.save(new PaymentTransaction(
                newTxRef("CAP"),
                p, null,
                PaymentTransactionType.CAPTURE, PaymentTransactionStatus.SUCCEEDED,
                p.getCapturedAmount(), attempt.getIdempotencyKey(), res.providerTransactionRef(),
                res.responseCode(), null, actor.userId(), actor.email(), correlationId
        ));
        historyRepository.save(new PaymentStatusHistory(
                p, prev, PaymentStatus.CAPTURED,
                "Payment captured (" + res.providerTransactionRef() + "); initiating order inventory confirmation",
                actor.userId(), actor.email(), correlationId
        ));
        recordPaymentOutbox(p, EventTypes.PAYMENT_CAPTURED, MessagingTopology.RK_PAY_EVENT_CAPTURED,
                res.providerTransactionRef(), null, null, false, actor, correlationId);
        return findOrCreateOrderConfirmAttempt(p, actor, correlationId);
    }

    private UUID findOrCreateOrderConfirmAttempt(Payment p, ActorContext actor, String correlationId) {
        List<PaymentAttempt> existing = attemptRepository.findByPaymentIdOrderByCreatedAtAsc(p.getId());
        for (PaymentAttempt a : existing) {
            if (a.getOperationType() == PaymentAttemptType.ORDER_CONFIRM
                    && (a.getStatus() == PaymentAttemptStatus.PENDING
                    || a.getStatus() == PaymentAttemptStatus.IN_PROGRESS
                    || a.getStatus() == PaymentAttemptStatus.FAILED_RETRYABLE)) {
                return a.getId();
            }
        }
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        PaymentAttempt confirmAttempt = attemptRepository.save(new PaymentAttempt(
                p, null, PaymentAttemptType.ORDER_CONFIRM,
                "pay:" + p.getId() + ":order-confirm:" + suffix,
                "ord-confirm:" + p.getId() + ":" + suffix,
                SimulationScenario.SUCCESS,
                p.getCapturedAmount(),
                5,
                correlationId
        ));
        return confirmAttempt.getId();
    }

    @Transactional
    public boolean recordAttemptRetryableFailure(UUID attemptId, String responseCode, String errCode, String message, long backoffSeconds) {
        PaymentAttempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Attempt not found"));
        boolean exhausted = attempt.getAttemptCount() >= attempt.getMaxAttempts();
        if (exhausted) {
            attempt.markTerminalFailure(responseCode, errCode, "Retries exhausted: " + message);
        } else {
            attempt.markRetryableFailure(
                    responseCode, errCode, message,
                    Instant.now().plusSeconds(Math.max(1L, backoffSeconds * Math.max(1, attempt.getAttemptCount())))
            );
        }
        attemptRepository.save(attempt);
        return exhausted;
    }

    @Transactional
    public void recordPaymentProviderTerminalFailure(
            UUID paymentId,
            UUID attemptId,
            PaymentTransactionType txType,
            String responseCode,
            String errCode,
            String message,
            ActorContext actor,
            String correlationId
    ) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        PaymentAttempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Attempt not found"));

        attempt.markTerminalFailure(responseCode, errCode, message);
        attemptRepository.save(attempt);

        if (p.getStatus() != PaymentStatus.FAILED && !p.getStatus().isTerminal() && !p.getStatus().isRefundable()) {
            PaymentStatus prev = p.getStatus();
            p.markFailed(errCode, message);
            p.updateOrderSyncStatus(PaymentOrderSyncStatus.SYNCHRONIZED, message);
            paymentRepository.save(p);
            transactionRepository.save(new PaymentTransaction(
                    newTxRef("FAIL"),
                    p, null, txType, PaymentTransactionStatus.FAILED,
                    p.getAmount(), attempt.getIdempotencyKey(), null,
                    responseCode, message, actor.userId(), actor.email(), correlationId
            ));
            historyRepository.save(new PaymentStatusHistory(
                    p, prev, PaymentStatus.FAILED, message, actor.userId(), actor.email(), correlationId
            ));
            recordPaymentOutbox(p, EventTypes.PAYMENT_FAILED, MessagingTopology.RK_PAY_EVENT_FAILED,
                    null, errCode, message, false, actor, correlationId);
        }
    }

    @Transactional
    public void recordOrderConfirmSucceeded(UUID paymentId, UUID confirmAttemptId, String reason) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        PaymentAttempt a = attemptRepository.findByIdForUpdate(confirmAttemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Attempt not found"));
        a.markSucceeded("ORDER_CONFIRMED", p.getProviderCaptureRef());
        p.updateOrderSyncStatus(PaymentOrderSyncStatus.SYNCHRONIZED, reason);
        attemptRepository.save(a);
        paymentRepository.save(p);
    }

    @Transactional
    public void markOrderConfirmRetryPending(UUID paymentId, UUID confirmAttemptId, String errCode, String reason, long backoffSeconds) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        PaymentAttempt a = attemptRepository.findByIdForUpdate(confirmAttemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Attempt not found"));
        a.markRetryableFailure("ORDER_SYNC_RETRY", errCode, reason,
                Instant.now().plusSeconds(Math.max(1L, backoffSeconds * Math.max(1, a.getAttemptCount()))));
        p.updateOrderSyncStatus(PaymentOrderSyncStatus.CONFIRM_PENDING, reason);
        attemptRepository.save(a);
        paymentRepository.save(p);
    }

    public record CompensationPrepResult(UUID refundId, UUID refundAttemptId, String providerRequestKey) {
    }

    @Transactional
    public CompensationPrepResult prepareCompensatingRefund(
            UUID paymentId,
            UUID confirmAttemptId,
            boolean expiredDuringConfirm,
            String reason,
            int maxAttempts,
            ActorContext actor,
            String correlationId
    ) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        if (confirmAttemptId != null) {
            attemptRepository.findByIdForUpdate(confirmAttemptId).ifPresent(a -> {
                a.markTerminalFailure("ORDER_CONFIRM_FAILED", "COMPENSATION_REQUIRED", reason);
                attemptRepository.save(a);
            });
        }

        if (p.getStatus() == PaymentStatus.REFUNDED) {
            return new CompensationPrepResult(null, null, null);
        }

        p.updateOrderSyncStatus(PaymentOrderSyncStatus.COMPENSATION_PENDING, reason);
        paymentRepository.save(p);

        String compKey = "pay:" + paymentId + ":comp-refund";
        Optional<Refund> existingCompRefund = refundRepository.findByIdempotencyKey(compKey);
        if (existingCompRefund.isPresent()) {
            Refund ref = existingCompRefund.get();
            Optional<PaymentAttempt> existingAtt = attemptRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId).stream()
                    .filter(a -> a.getOperationType() == PaymentAttemptType.COMPENSATING_REFUND
                            && ref.getId().equals(a.getRefundId()))
                    .findFirst();
            return new CompensationPrepResult(
                    ref.getId(),
                    existingAtt.map(PaymentAttempt::getId).orElse(null),
                    existingAtt.map(PaymentAttempt::getProviderRequestKey).orElse(compKey)
            );
        }

        BigDecimal remaining = p.getRefundableAmount();
        if (remaining.signum() <= 0) {
            return new CompensationPrepResult(null, null, null);
        }

        UUID refundId = UUID.randomUUID();
        String refundNumber = newRefundNumber();
        String tag = expiredDuringConfirm ? "[INVENTORY_EXPIRED] " : "[INVENTORY_CONFIRM_FAILED] ";
        Refund refund = refundRepository.save(new Refund(
                refundId,
                refundNumber,
                p,
                compKey,
                PaymentMappers.sha256Hex(compKey + "|" + remaining),
                RefundType.COMPENSATION,
                remaining,
                tag + (reason != null ? reason : "Compensating refund due to inventory confirmation failure"),
                actor.userId(),
                actor.email(),
                correlationId
        ));

        String providerKey = "prov:" + paymentId + ":comp-refund:" + refundId;
        PaymentAttempt compAttempt = attemptRepository.save(new PaymentAttempt(
                p, refund.getId(), PaymentAttemptType.COMPENSATING_REFUND,
                compKey, providerKey, SimulationScenario.SUCCESS,
                remaining, maxAttempts, correlationId
        ));
        return new CompensationPrepResult(refund.getId(), compAttempt.getId(), providerKey);
    }

    @Transactional
    public UUID prepareCaptureAttemptForAuthorized(
            UUID paymentId,
            String idempotencyKey,
            String requestHash,
            SimulationScenario scenario,
            int maxAttempts,
            ActorContext actor,
            String correlationId
    ) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        if (p.getStatus() != PaymentStatus.AUTHORIZED) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Payment " + p.getPaymentNumber() + " cannot be captured in status " + p.getStatus()
            );
        }
        String effKey = (idempotencyKey != null && !idempotencyKey.isBlank())
                ? idempotencyKey.trim()
                : "cap:" + paymentId + ":" + UUID.randomUUID().toString().substring(0, 8);
        String provKey = "prov:" + paymentId + ":capture:" + effKey;
        PaymentAttempt attempt = attemptRepository.save(new PaymentAttempt(
                p, null, PaymentAttemptType.CAPTURE, effKey, provKey,
                scenario != null ? scenario : p.getSimulationScenario(),
                p.getAmount(), maxAttempts, correlationId
        ));
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            idempotencyKeyRepository.saveAndFlush(new PaymentIdempotencyKey(
                    effKey, PaymentIdempotencyScope.CAPTURE_PAYMENT, requestHash, p, null, actor.userId()
            ));
        }
        p.updateOrderSyncStatus(PaymentOrderSyncStatus.LOCKED, "Capture initiated");
        paymentRepository.save(p);
        return attempt.getId();
    }

    @Transactional
    public void recordVoidSucceeded(UUID paymentId, String reason, ProviderResult voidRes, ActorContext actor, String correlationId) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        if (p.getStatus() == PaymentStatus.VOIDED) {
            return;
        }
        if (p.getStatus() != PaymentStatus.AUTHORIZED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Only AUTHORIZED payments can be voided (current=" + p.getStatus() + ")");
        }
        PaymentStatus prev = p.getStatus();
        p.markVoided(reason);
        paymentRepository.save(p);
        String key = "void:" + paymentId + ":" + UUID.randomUUID().toString().substring(0, 8);
        transactionRepository.save(new PaymentTransaction(
                newTxRef("VOID"), p, null, PaymentTransactionType.VOID, PaymentTransactionStatus.SUCCEEDED,
                p.getAmount(), key, voidRes.providerTransactionRef(), voidRes.responseCode(),
                reason, actor.userId(), actor.email(), correlationId
        ));
        historyRepository.save(new PaymentStatusHistory(
                p, prev, PaymentStatus.VOIDED, reason, actor.userId(), actor.email(), correlationId
        ));
        recordPaymentOutbox(p, EventTypes.PAYMENT_VOIDED, MessagingTopology.RK_PAY_EVENT_VOIDED,
                voidRes.providerTransactionRef(), null, reason, false, actor, correlationId);
    }

    @Transactional
    public void recordCancelSucceeded(UUID paymentId, String reason, ActorContext actor, String correlationId) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        if (p.getStatus() == PaymentStatus.CANCELLED) {
            return;
        }
        if (p.getStatus() != PaymentStatus.PENDING) {
            throw new BusinessException(ErrorCode.CONFLICT, "Only PENDING payments can be cancelled (current=" + p.getStatus() + ")");
        }
        PaymentStatus prev = p.getStatus();
        p.markCancelled(reason);
        paymentRepository.save(p);
        String key = "cancel:" + paymentId + ":" + UUID.randomUUID().toString().substring(0, 8);
        transactionRepository.save(new PaymentTransaction(
                newTxRef("CXL"), p, null, PaymentTransactionType.CANCELLATION, PaymentTransactionStatus.SUCCEEDED,
                BigDecimal.ZERO, key, null, "CANCELLED_OK",
                reason, actor.userId(), actor.email(), correlationId
        ));
        historyRepository.save(new PaymentStatusHistory(
                p, prev, PaymentStatus.CANCELLED, reason, actor.userId(), actor.email(), correlationId
        ));
    }

    @Transactional
    public UUID prepareFailedPaymentRetry(UUID paymentId, SimulationScenario scenario, int maxAttempts, ActorContext actor, String correlationId) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        if (p.getStatus() != PaymentStatus.FAILED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Only FAILED payments can initiate payment retry (current=" + p.getStatus() + ")");
        }
        SimulationScenario effectiveScenario = scenario != null ? scenario : SimulationScenario.SUCCESS;
        PaymentStatus prev = p.getStatus();
        p.prepareForRetry(effectiveScenario);
        paymentRepository.save(p);
        historyRepository.save(new PaymentStatusHistory(
                p, prev, PaymentStatus.PENDING, "Payment recovery retry initiated",
                actor.userId(), actor.email(), correlationId
        ));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String idemKey = "pay:" + paymentId + ":retry:" + suffix;
        String provKey = "prov:" + paymentId + ":retry:" + suffix;
        PaymentAttempt attempt = attemptRepository.save(new PaymentAttempt(
                p, null, PaymentAttemptType.AUTHORIZE_AND_CAPTURE,
                idemKey, provKey, effectiveScenario, p.getAmount(), maxAttempts, correlationId
        ));
        return attempt.getId();
    }

    public record RefundPrepResult(boolean idempotentHit, UUID refundId, UUID attemptId, String providerRequestKey, String captureRef, BigDecimal amount, String currency) {
    }

    /**
     * Reserves refund budget under a pessimistic write lock on Payment so concurrent refunds
     * cannot collectively exceed capturedAmount, then commits and releases the lock before calling provider.
     */
    @Transactional
    public RefundPrepResult reserveRefundBudgetAndCreateAttempt(
            UUID paymentId,
            String idempotencyKey,
            String requestHash,
            BigDecimal amount,
            String reason,
            SimulationScenario scenario,
            int maxAttempts,
            ActorContext actor,
            String correlationId
    ) {
        Optional<PaymentIdempotencyKey> existingKey = idempotencyKeyRepository.findByIdempotencyKey(idempotencyKey);
        if (existingKey.isPresent()) {
            PaymentIdempotencyKey k = existingKey.get();
            if (!k.getRequestHash().equals(requestHash)) {
                throw new BusinessException(ErrorCode.CONFLICT, "Refund idempotency key already used with different request payload");
            }
            return new RefundPrepResult(true, k.getRefundId(), null, null, null, null, null);
        }

        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        if (!p.getStatus().isRefundable()) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Payment " + p.getPaymentNumber() + " cannot be refunded in status " + p.getStatus()
            );
        }

        BigDecimal normalizedAmount = amount.setScale(4, RoundingMode.HALF_UP);
        List<Refund> existingRefunds = refundRepository.findByPaymentIdOrderByCreatedAtDesc(paymentId);
        BigDecimal committedAndReserved = existingRefunds.stream()
                .filter(r -> r.getStatus() == RefundStatus.SUCCEEDED
                        || r.getStatus() == RefundStatus.PENDING
                        || r.getStatus() == RefundStatus.PROCESSING)
                .map(Refund::getAmount)
                .reduce(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), BigDecimal::add);

        BigDecimal remainingBudget = p.getCapturedAmount().subtract(committedAndReserved).setScale(4, RoundingMode.HALF_UP);
        if (normalizedAmount.compareTo(remainingBudget) > 0) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Refund amount " + normalizedAmount + " exceeds remaining refundable balance " + remainingBudget
            );
        }

        RefundType refundType = normalizedAmount.compareTo(remainingBudget) == 0 && committedAndReserved.signum() == 0
                ? RefundType.FULL
                : RefundType.PARTIAL;
        UUID refundId = UUID.randomUUID();
        Refund refund = refundRepository.save(new Refund(
                refundId,
                newRefundNumber(),
                p,
                idempotencyKey,
                requestHash,
                refundType,
                normalizedAmount,
                reason.trim(),
                actor.userId(),
                actor.email(),
                correlationId
        ));

        String attemptKey = "ref:" + refundId + ":" + idempotencyKey;
        String provKey = "prov-ref:" + refundId;
        PaymentAttempt attempt = attemptRepository.save(new PaymentAttempt(
                p, refundId, PaymentAttemptType.REFUND, attemptKey, provKey,
                scenario != null ? scenario : SimulationScenario.SUCCESS,
                normalizedAmount, maxAttempts, correlationId
        ));

        idempotencyKeyRepository.saveAndFlush(new PaymentIdempotencyKey(
                idempotencyKey, PaymentIdempotencyScope.REFUND_PAYMENT, requestHash,
                p, refundId, actor.userId()
        ));
        return new RefundPrepResult(
                false, refundId, attempt.getId(), provKey,
                p.getProviderCaptureRef(), normalizedAmount, p.getCurrency()
        );
    }

    @Transactional
    public Payment recordRefundSucceeded(
            UUID paymentId,
            UUID refundId,
            UUID attemptId,
            ProviderResult res,
            boolean compensation,
            ActorContext actor,
            String correlationId
    ) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        Refund refund = refundRepository.findByIdForUpdate(refundId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Refund not found"));
        PaymentAttempt attempt = attemptId != null
                ? attemptRepository.findByIdForUpdate(attemptId).orElse(null)
                : null;

        if (refund.getStatus() == RefundStatus.SUCCEEDED) {
            if (attempt != null) {
                attempt.markSucceeded(res.responseCode(), res.providerTransactionRef());
                attemptRepository.save(attempt);
            }
            return p;
        }

        PaymentStatus prev = p.getStatus();
        p.applyRefund(refund.getAmount());
        if (compensation) {
            p.updateOrderSyncStatus(PaymentOrderSyncStatus.COMPENSATED, refund.getReason());
        }
        refund.markSucceeded(res.providerTransactionRef());
        if (attempt != null) {
            if (compensation) {
                attempt.markCompensated(res.responseCode(), res.providerTransactionRef());
            } else {
                attempt.markSucceeded(res.responseCode(), res.providerTransactionRef());
            }
            attemptRepository.save(attempt);
        }
        paymentRepository.save(p);
        refundRepository.save(refund);

        PaymentTransactionType txType = compensation
                ? PaymentTransactionType.COMPENSATION_REFUND
                : PaymentTransactionType.REFUND;
        transactionRepository.save(new PaymentTransaction(
                newTxRef("REF"),
                p, refund.getId(), txType, PaymentTransactionStatus.SUCCEEDED,
                refund.getAmount(), refund.getIdempotencyKey(), res.providerTransactionRef(),
                res.responseCode(), null, actor.userId(), actor.email(), correlationId
        ));
        historyRepository.save(new PaymentStatusHistory(
                p, prev, p.getStatus(),
                (compensation ? "Compensating refund completed: " : "Refund settled: ") + refund.getAmount() + " " + p.getCurrency(),
                actor.userId(), actor.email(), correlationId
        ));
        recordPaymentOutbox(p, EventTypes.PAYMENT_REFUNDED, MessagingTopology.RK_PAY_EVENT_REFUNDED,
                res.providerTransactionRef(), null, refund.getReason(), compensation, actor, correlationId);
        return p;
    }

    @Transactional
    public void recordRefundTerminalFailure(
            UUID paymentId,
            UUID refundId,
            UUID attemptId,
            String responseCode,
            String errCode,
            String reason,
            ActorContext actor,
            String correlationId
    ) {
        Payment p = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found"));
        Refund refund = refundRepository.findByIdForUpdate(refundId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Refund not found"));
        PaymentAttempt attempt = attemptId != null
                ? attemptRepository.findByIdForUpdate(attemptId).orElse(null)
                : null;
        if (attempt != null) {
            attempt.markTerminalFailure(responseCode, errCode, reason);
            attemptRepository.save(attempt);
        }
        if (refund.getStatus() != RefundStatus.FAILED) {
            refund.markFailed(errCode, reason);
            refundRepository.save(refund);
            transactionRepository.save(new PaymentTransaction(
                    newTxRef("RFAIL"),
                    p, refund.getId(), PaymentTransactionType.REFUND, PaymentTransactionStatus.FAILED,
                    refund.getAmount(), refund.getIdempotencyKey(), null,
                    responseCode, reason, actor.userId(), actor.email(), correlationId
            ));
        }
    }

    private static String newTxRef(String prefix) {
        return "TX-" + prefix + "-" + NUM_DATE.format(Instant.now()) + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private static String newRefundNumber() {
        return "REF-" + NUM_DATE.format(Instant.now()) + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private void recordPaymentOutbox(
            Payment p,
            String eventType,
            String routingKey,
            String providerRef,
            String failureCode,
            String failureReason,
            boolean compensationRefund,
            ActorContext actor,
            String correlationId
    ) {
        if (outboxRecorder == null) {
            return;
        }
        String corr = (correlationId != null && !correlationId.isBlank()) ? correlationId : p.getCorrelationId();
        OrderFlowEventEnvelope<PaymentEventPayload> env = outboxRecorder.newEnvelope(
                eventType,
                corr,
                null,
                null,
                p.getOrderId().toString(),
                new PaymentEventPayload(
                        null,
                        p.getOrderId(),
                        p.getOrderNumber(),
                        p.getId(),
                        p.getPaymentNumber(),
                        p.getStatus().name(),
                        p.getAmount(),
                        p.getCapturedAmount(),
                        p.getRefundedAmount(),
                        p.getCurrency(),
                        providerRef,
                        failureCode,
                        failureReason,
                        compensationRefund,
                        actor != null ? actor.userId() : null,
                        actor != null ? actor.email() : null
                )
        );
        outboxRecorder.record(MessagingTopology.EXCHANGE_EVENTS, routingKey, "PAYMENT", env);
    }
}
