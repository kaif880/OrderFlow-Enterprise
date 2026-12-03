package com.orderflow.payment.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.payment.dto.PaymentDtos.CompensatePaymentRequest;
import com.orderflow.payment.dto.PaymentDtos.PaymentDetailResponse;
import com.orderflow.payment.service.PaymentOrchestrationService;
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
 * Authenticated internal reconciliation endpoints invoked solely by Order Service
 * using SCOPE_ORDER_ORCHESTRATION tokens. Blocked at Gateway edge.
 */
@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/payments/internal")
@PreAuthorize("hasAuthority('SCOPE_ORDER_ORCHESTRATION')")
@Hidden
public class PaymentInternalController {

    private final PaymentOrchestrationService orchestrationService;
    private final ApiResponseFactory responseFactory;

    public PaymentInternalController(
            PaymentOrchestrationService orchestrationService,
            ApiResponseFactory responseFactory
    ) {
        this.orchestrationService = orchestrationService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/by-order/{orderId}")
    public ApiResponse<PaymentDetailResponse> getLatestByOrder(
            @PathVariable UUID orderId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(orchestrationService.getLatestPaymentByOrder(orderId), request);
    }

    @PostMapping("/{paymentId}/compensate")
    public ApiResponse<PaymentDetailResponse> compensate(
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) CompensatePaymentRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(orchestrationService.compensatePaymentInternal(paymentId, body), request);
    }
}
