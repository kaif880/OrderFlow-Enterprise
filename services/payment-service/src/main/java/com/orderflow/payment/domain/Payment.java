package com.orderflow.payment.domain;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    private UUID id;

    @Column(name = "payment_number", nullable = false, length = 64, unique = true)
    private String paymentNumber;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "order_number", nullable = false, length = 64)
    private String orderNumber;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_code", length = 64)
    private String customerCode;

    @Column(name = "customer_email", length = 255)
    private String customerEmail;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private PaymentStatus status = PaymentStatus.PENDING;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "USD";

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "authorized_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal authorizedAmount = zero();

    @Column(name = "captured_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal capturedAmount = zero();

    @Column(name = "refunded_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal refundedAmount = zero();

    @Column(name = "payment_method_label", nullable = false, length = 64)
    private String paymentMethodLabel;

    @Column(name = "payment_token_ref", nullable = false, length = 64)
    private String paymentTokenRef;

    @Column(name = "provider_name", nullable = false, length = 64)
    private String providerName = "ORDERFLOW_SIM_GATEWAY";

    @Column(name = "provider_authorization_ref", length = 128)
    private String providerAuthorizationRef;

    @Column(name = "provider_capture_ref", length = 128)
    private String providerCaptureRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_sync_status", nullable = false, length = 32)
    private PaymentOrderSyncStatus orderSyncStatus = PaymentOrderSyncStatus.NONE;

    @Enumerated(EnumType.STRING)
    @Column(name = "simulation_scenario", nullable = false, length = 40)
    private SimulationScenario simulationScenario = SimulationScenario.SUCCESS;

    @Column(name = "failure_code", length = 64)
    private String failureCode;

    @Column(name = "failure_reason", length = 1000)
    private String failureReason;

    @Column(name = "created_by_user_id", length = 64)
    private String createdByUserId;

    @Column(name = "created_by_email", length = 255)
    private String createdByEmail;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "authorized_at")
    private Instant authorizedAt;

    @Column(name = "captured_at")
    private Instant capturedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Payment() {
    }

    public Payment(
            UUID id,
            String paymentNumber,
            UUID orderId,
            String orderNumber,
            UUID customerId,
            String customerCode,
            String customerEmail,
            String currency,
            BigDecimal amount,
            String paymentMethodLabel,
            String paymentTokenRef,
            SimulationScenario simulationScenario,
            String createdByUserId,
            String createdByEmail,
            String correlationId
    ) {
        this.id = id != null ? id : UUID.randomUUID();
        this.paymentNumber = paymentNumber;
        this.orderId = orderId;
        this.orderNumber = orderNumber;
        this.customerId = customerId;
        this.customerCode = customerCode;
        this.customerEmail = customerEmail;
        this.status = PaymentStatus.PENDING;
        this.currency = currency;
        this.amount = normalize(amount);
        this.authorizedAmount = zero();
        this.capturedAmount = zero();
        this.refundedAmount = zero();
        this.paymentMethodLabel = paymentMethodLabel;
        this.paymentTokenRef = paymentTokenRef;
        this.simulationScenario = simulationScenario != null ? simulationScenario : SimulationScenario.SUCCESS;
        this.orderSyncStatus = PaymentOrderSyncStatus.LOCKED;
        this.createdByUserId = createdByUserId;
        this.createdByEmail = createdByEmail;
        this.correlationId = correlationId;
        enforceMoneyInvariant();
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (id == null) {
            id = UUID.randomUUID();
        }
        createdAt = now;
        updatedAt = now;
        enforceMoneyInvariant();
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
        enforceMoneyInvariant();
    }

    public PaymentStatus transitionTo(PaymentStatus next, String reason) {
        if (!this.status.canTransitionTo(next)) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Invalid payment state transition from " + this.status + " to " + next
            );
        }
        PaymentStatus prev = this.status;
        this.status = next;
        if (next == PaymentStatus.FAILED) {
            this.failureReason = truncate(reason, 1000);
        } else if (next == PaymentStatus.AUTHORIZED || next == PaymentStatus.CAPTURED || next == PaymentStatus.PENDING) {
            this.failureCode = null;
            this.failureReason = null;
        }
        return prev;
    }

    public void markAuthorized(String providerAuthRef, Instant when) {
        transitionTo(PaymentStatus.AUTHORIZED, null);
        this.authorizedAmount = this.amount;
        this.providerAuthorizationRef = providerAuthRef;
        this.authorizedAt = when != null ? when : Instant.now();
        enforceMoneyInvariant();
    }

    public void markCaptured(String providerCapRef, String providerAuthRef, Instant when) {
        transitionTo(PaymentStatus.CAPTURED, null);
        if (this.authorizedAmount.signum() == 0) {
            this.authorizedAmount = this.amount;
            this.authorizedAt = when != null ? when : Instant.now();
        }
        if (providerAuthRef != null && this.providerAuthorizationRef == null) {
            this.providerAuthorizationRef = providerAuthRef;
        }
        this.capturedAmount = this.amount;
        this.providerCaptureRef = providerCapRef;
        this.capturedAt = when != null ? when : Instant.now();
        this.orderSyncStatus = PaymentOrderSyncStatus.CONFIRM_PENDING;
        enforceMoneyInvariant();
    }

    public void markFailed(String code, String reason) {
        this.failureCode = code;
        transitionTo(PaymentStatus.FAILED, reason);
    }

    public void markCancelled(String reason) {
        this.failureReason = truncate(reason, 1000);
        transitionTo(PaymentStatus.CANCELLED, reason);
        this.orderSyncStatus = PaymentOrderSyncStatus.SYNCHRONIZED;
    }

    public void markVoided(String reason) {
        this.authorizedAmount = zero();
        this.failureReason = truncate(reason, 1000);
        transitionTo(PaymentStatus.VOIDED, reason);
        this.orderSyncStatus = PaymentOrderSyncStatus.SYNCHRONIZED;
        enforceMoneyInvariant();
    }

    public void applyRefund(BigDecimal refundDelta) {
        BigDecimal normalizedDelta = normalize(refundDelta);
        if (normalizedDelta.signum() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Refund amount must be positive");
        }
        BigDecimal nextRefunded = this.refundedAmount.add(normalizedDelta).setScale(4, RoundingMode.HALF_UP);
        if (nextRefunded.compareTo(this.capturedAmount) > 0) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Refund amount exceeds remaining refundable balance (" + getRefundableAmount() + ")"
            );
        }
        this.refundedAmount = nextRefunded;
        PaymentStatus target = nextRefunded.compareTo(this.capturedAmount) == 0
                ? PaymentStatus.REFUNDED
                : PaymentStatus.PARTIALLY_REFUNDED;
        transitionTo(target, "Refund settled (" + normalizedDelta + " " + currency + ")");
        enforceMoneyInvariant();
    }

    public void prepareForRetry(SimulationScenario nextScenario) {
        transitionTo(PaymentStatus.PENDING, "Payment retry initiated");
        if (nextScenario != null) {
            this.simulationScenario = nextScenario;
        }
        this.orderSyncStatus = PaymentOrderSyncStatus.LOCKED;
    }

    public void updateOrderSyncStatus(PaymentOrderSyncStatus syncStatus, String reason) {
        this.orderSyncStatus = syncStatus;
        if (syncStatus == PaymentOrderSyncStatus.SYNC_FAILED || syncStatus == PaymentOrderSyncStatus.COMPENSATION_PENDING) {
            if (reason != null && !reason.isBlank()) {
                this.failureReason = truncate(reason, 1000);
            }
        }
    }

    public BigDecimal getRefundableAmount() {
        return this.capturedAmount.subtract(this.refundedAmount).setScale(4, RoundingMode.HALF_UP);
    }

    private void enforceMoneyInvariant() {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalStateException("Payment amount must be positive");
        }
        if (authorizedAmount.signum() < 0 || authorizedAmount.compareTo(amount) > 0) {
            throw new IllegalStateException("Authorized amount out of bounds");
        }
        if (capturedAmount.signum() < 0 || capturedAmount.compareTo(amount) > 0) {
            throw new IllegalStateException("Captured amount out of bounds");
        }
        if (refundedAmount.signum() < 0 || refundedAmount.compareTo(capturedAmount) > 0) {
            throw new IllegalStateException("Refunded amount cannot exceed captured amount");
        }
    }

    private static BigDecimal normalize(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    public UUID getId() { return id; }
    public String getPaymentNumber() { return paymentNumber; }
    public UUID getOrderId() { return orderId; }
    public String getOrderNumber() { return orderNumber; }
    public UUID getCustomerId() { return customerId; }
    public String getCustomerCode() { return customerCode; }
    public String getCustomerEmail() { return customerEmail; }
    public PaymentStatus getStatus() { return status; }
    public String getCurrency() { return currency; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getAuthorizedAmount() { return authorizedAmount; }
    public BigDecimal getCapturedAmount() { return capturedAmount; }
    public BigDecimal getRefundedAmount() { return refundedAmount; }
    public String getPaymentMethodLabel() { return paymentMethodLabel; }
    public String getPaymentTokenRef() { return paymentTokenRef; }
    public String getProviderName() { return providerName; }
    public String getProviderAuthorizationRef() { return providerAuthorizationRef; }
    public String getProviderCaptureRef() { return providerCaptureRef; }
    public PaymentOrderSyncStatus getOrderSyncStatus() { return orderSyncStatus; }
    public SimulationScenario getSimulationScenario() { return simulationScenario; }
    public String getFailureCode() { return failureCode; }
    public String getFailureReason() { return failureReason; }
    public String getCreatedByUserId() { return createdByUserId; }
    public String getCreatedByEmail() { return createdByEmail; }
    public String getCorrelationId() { return correlationId; }
    public Instant getAuthorizedAt() { return authorizedAt; }
    public Instant getCapturedAt() { return capturedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
