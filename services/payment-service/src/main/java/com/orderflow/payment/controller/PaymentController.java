package com.orderflow.payment.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.payment.domain.PaymentOrderSyncStatus;
import com.orderflow.payment.domain.PaymentStatus;
import com.orderflow.payment.domain.PaymentTransactionStatus;
import com.orderflow.payment.domain.PaymentTransactionType;
import com.orderflow.payment.domain.RefundStatus;
import com.orderflow.payment.domain.RefundType;
import com.orderflow.payment.dto.PaymentDtos.CapturePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.CreatePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.CreateRefundRequest;
import com.orderflow.payment.dto.PaymentDtos.PaymentActionRequest;
import com.orderflow.payment.dto.PaymentDtos.PaymentDetailResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentMetricsSummaryResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentReconciliationResponse;
import com.orderflow.payment.dto.PaymentDtos.PaymentSummaryItem;
import com.orderflow.payment.dto.PaymentDtos.PaymentTransactionResponse;
import com.orderflow.payment.dto.PaymentDtos.RefundResponse;
import com.orderflow.payment.dto.PaymentDtos.RetryPaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.SimulationCapabilitiesResponse;
import com.orderflow.payment.service.PaymentOrchestrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/payments")
@Tag(name = "Payments & Refunds", description = "Simulated payment authorization, idempotent capture, refunds, recovery, and immutable transaction ledger")
public class PaymentController {

    private final PaymentOrchestrationService orchestrationService;
    private final ApiResponseFactory responseFactory;

    public PaymentController(PaymentOrchestrationService orchestrationService, ApiResponseFactory responseFactory) {
        this.orchestrationService = orchestrationService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Get real-time payment, failure, and refund summary metrics")
    public ApiResponse<PaymentMetricsSummaryResponse> getSummary(HttpServletRequest request) {
        return responseFactory.ok(orchestrationService.getSummary(), request);
    }

    @GetMapping("/simulation-capabilities")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Inspect whether simulated failure injection controls are enabled in this environment")
    public ApiResponse<SimulationCapabilitiesResponse> getSimulationCapabilities(HttpServletRequest request) {
        return responseFactory.ok(orchestrationService.getSimulationStatus(), request);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER', 'OPERATIONS_MANAGER')")
    @Operation(summary = "List payments with status, order sync, failure queue filter, search, and pagination")
    public ApiResponse<PageResponse<PaymentSummaryItem>> listPayments(
            @RequestParam(required = false) PaymentStatus status,
            @RequestParam(required = false) PaymentOrderSyncStatus syncStatus,
            @RequestParam(required = false) UUID orderId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean failedOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.listPayments(status, syncStatus, orderId, search, failedOnly, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/transactions")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Query immutable append-only payment transaction ledger")
    public ApiResponse<PageResponse<PaymentTransactionResponse>> listTransactions(
            @RequestParam(required = false) UUID paymentId,
            @RequestParam(required = false) UUID orderId,
            @RequestParam(required = false) PaymentTransactionType transactionType,
            @RequestParam(required = false) PaymentTransactionStatus status,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "occurredAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.listTransactions(paymentId, orderId, transactionType, status, search, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/refunds")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER', 'OPERATIONS_MANAGER')")
    @Operation(summary = "List partial, full, and compensating refunds")
    public ApiResponse<PageResponse<RefundResponse>> listRefunds(
            @RequestParam(required = false) UUID paymentId,
            @RequestParam(required = false) UUID orderId,
            @RequestParam(required = false) RefundStatus status,
            @RequestParam(required = false) RefundType refundType,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.listRefunds(paymentId, orderId, status, refundType, search, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/by-order/{orderId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Get the latest payment and transaction trail for a given order")
    public ApiResponse<PaymentDetailResponse> getLatestByOrder(
            @PathVariable UUID orderId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(orchestrationService.getLatestPaymentByOrder(orderId), request);
    }

    @GetMapping("/{paymentId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Get full payment details, attempts, transactions, refunds, and status history")
    public ApiResponse<PaymentDetailResponse> getPayment(
            @PathVariable UUID paymentId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(orchestrationService.getPayment(paymentId), request);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER')")
    @Operation(summary = "Initiate an idempotent simulated payment (authorize-only or authorize-and-capture) using authoritative order totals")
    public ResponseEntity<ApiResponse<PaymentDetailResponse>> createPayment(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreatePaymentRequest body,
            HttpServletRequest request
    ) {
        PaymentDetailResponse created = orchestrationService.createPayment(body, PaymentSecurityActorExtractor.fromJwt(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(created, request));
    }

    @PostMapping("/{paymentId}/capture")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER')")
    @Operation(summary = "Capture an AUTHORIZED payment and confirm order inventory reservations")
    public ApiResponse<PaymentDetailResponse> capturePayment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) CapturePaymentRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.captureAuthorizedPayment(paymentId, body, PaymentSecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/{paymentId}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER')")
    @Operation(summary = "Cancel a PENDING payment if no settlement occurred on the provider")
    public ApiResponse<PaymentDetailResponse> cancelPayment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) PaymentActionRequest body,
            HttpServletRequest request
    ) {
        String reason = body != null ? body.reason() : null;
        return responseFactory.ok(
                orchestrationService.cancelPayment(paymentId, reason, PaymentSecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/{paymentId}/void")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER')")
    @Operation(summary = "Void an AUTHORIZED payment and release the order payment lock")
    public ApiResponse<PaymentDetailResponse> voidPayment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) PaymentActionRequest body,
            HttpServletRequest request
    ) {
        String reason = body != null ? body.reason() : null;
        return responseFactory.ok(
                orchestrationService.voidPayment(paymentId, reason, PaymentSecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/{paymentId}/retry")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER')")
    @Operation(summary = "Retry a FAILED payment or recover an interrupted attempt / order sync")
    public ApiResponse<PaymentDetailResponse> retryPayment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) RetryPaymentRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.retryPayment(paymentId, body, PaymentSecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/{paymentId}/refunds")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER')")
    @Operation(summary = "Issue an idempotent partial or full refund bounded safely by captured balance")
    public ResponseEntity<ApiResponse<RefundResponse>> refundPayment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID paymentId,
            @Valid @RequestBody CreateRefundRequest body,
            HttpServletRequest request
    ) {
        RefundResponse refund = orchestrationService.refundPayment(paymentId, body, PaymentSecurityActorExtractor.fromJwt(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(refund, request));
    }

    @PostMapping("/reconcile")
    @PreAuthorize("hasAnyRole('ADMIN', 'FINANCE_MANAGER')")
    @Operation(summary = "Execute an on-demand payment and order-sync reconciliation sweep")
    public ApiResponse<PaymentReconciliationResponse> reconcileNow(HttpServletRequest request) {
        return responseFactory.ok(orchestrationService.reconcilePendingPayments(), request);
    }
}
