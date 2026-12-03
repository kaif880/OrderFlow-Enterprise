package com.orderflow.order.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderPaymentContextResponse;
import com.orderflow.order.dto.OrderDtos.PaymentCaptureConfirmRequest;
import com.orderflow.order.dto.OrderDtos.PaymentCaptureConfirmResponse;
import com.orderflow.order.dto.OrderDtos.PaymentLockRequest;
import com.orderflow.order.dto.OrderDtos.PaymentRefundSyncRequest;
import com.orderflow.order.dto.OrderDtos.PaymentStatusSyncRequest;
import com.orderflow.order.service.OrderOrchestrationService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Authenticated least-privilege internal coordination endpoints invoked exclusively
 * by Payment Service using SCOPE_PAYMENT_ORCHESTRATION tokens.
 */
@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/orders/internal")
@PreAuthorize("hasAuthority('SCOPE_PAYMENT_ORCHESTRATION')")
@Hidden
public class OrderInternalPaymentController {

    private final OrderOrchestrationService orchestrationService;
    private final ApiResponseFactory responseFactory;

    public OrderInternalPaymentController(
            OrderOrchestrationService orchestrationService,
            ApiResponseFactory responseFactory
    ) {
        this.orchestrationService = orchestrationService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/{orderId}/payment-context")
    public ApiResponse<OrderPaymentContextResponse> getPaymentContext(
            @PathVariable UUID orderId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(orchestrationService.getPaymentContext(orderId), request);
    }

    @PostMapping("/{orderId}/payment-lock")
    public ApiResponse<OrderPaymentContextResponse> lockForPayment(
            @PathVariable UUID orderId,
            @Valid @RequestBody PaymentLockRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.lockOrderForPayment(orderId, body, actor(body.actorUserId(), body.actorEmail())),
                request
        );
    }

    @PostMapping("/{orderId}/payment-authorized")
    public ApiResponse<OrderDetailResponse> markPaymentAuthorized(
            @PathVariable UUID orderId,
            @Valid @RequestBody PaymentStatusSyncRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.markPaymentAuthorized(orderId, body, actor(body.actorUserId(), body.actorEmail())),
                request
        );
    }

    @PostMapping("/{orderId}/payment-failed")
    public ApiResponse<OrderDetailResponse> markPaymentFailed(
            @PathVariable UUID orderId,
            @Valid @RequestBody PaymentStatusSyncRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.markPaymentFailed(orderId, body, actor(body.actorUserId(), body.actorEmail())),
                request
        );
    }

    @PostMapping("/{orderId}/payment-released")
    public ApiResponse<OrderDetailResponse> releasePaymentLock(
            @PathVariable UUID orderId,
            @Valid @RequestBody PaymentStatusSyncRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.releasePaymentLock(orderId, body, actor(body.actorUserId(), body.actorEmail())),
                request
        );
    }

    @PostMapping("/{orderId}/payment-captured-confirm")
    public ApiResponse<PaymentCaptureConfirmResponse> captureAndConfirmInventory(
            @PathVariable UUID orderId,
            @Valid @RequestBody PaymentCaptureConfirmRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.confirmOrderAfterPayment(orderId, body, actor(body.actorUserId(), body.actorEmail())),
                request
        );
    }

    @PostMapping("/{orderId}/payment-compensated")
    public ApiResponse<OrderDetailResponse> completeCompensatedOrder(
            @PathVariable UUID orderId,
            @Valid @RequestBody PaymentRefundSyncRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.completeCompensatedOrder(orderId, body, actor(body.actorUserId(), body.actorEmail())),
                request
        );
    }

    @PostMapping("/{orderId}/payment-refund-sync")
    public ApiResponse<OrderDetailResponse> syncConfirmedOrderRefund(
            @PathVariable UUID orderId,
            @Valid @RequestBody PaymentRefundSyncRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.syncConfirmedOrderRefund(orderId, body),
                request
        );
    }

    private static ActorContext actor(String userId, String email) {
        String id = (userId != null && !userId.isBlank()) ? userId : "payment-service";
        String em = (email != null && !email.isBlank()) ? email : "payment-service@internal.orderflow.local";
        return new ActorContext(id, em);
    }
}
