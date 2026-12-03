package com.orderflow.order.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.order.domain.OrderStatus;
import com.orderflow.order.dto.OrderDtos.CancelOrderRequest;
import com.orderflow.order.dto.OrderDtos.CreateOrderRequest;
import com.orderflow.order.dto.OrderDtos.OrderDetailResponse;
import com.orderflow.order.dto.OrderDtos.OrderMetricsSummaryResponse;
import com.orderflow.order.dto.OrderDtos.OrderSummaryItem;
import com.orderflow.order.dto.OrderDtos.ReconciliationSweepResponse;
import com.orderflow.order.service.OrderOrchestrationService;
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
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/orders")
@Tag(name = "Orders & Orchestration", description = "Order lifecycle management, state machine, intent orchestration, compensation, and recovery")
public class OrderController {

    private final OrderOrchestrationService orchestrationService;
    private final ApiResponseFactory responseFactory;

    public OrderController(OrderOrchestrationService orchestrationService, ApiResponseFactory responseFactory) {
        this.orchestrationService = orchestrationService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "Get real-time order metrics summary across lifecycle states")
    public ApiResponse<OrderMetricsSummaryResponse> getSummary(HttpServletRequest request) {
        return responseFactory.ok(orchestrationService.getSummary(), request);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "List orders with status, customer, warehouse, failed-recovery filter, search, and pagination")
    public ApiResponse<PageResponse<OrderSummaryItem>> listOrders(
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean failedOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.listOrders(status, customerId, warehouseId, search, failedOnly, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/{orderId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "Get order detail with immutable snapshots, line reservations, status history, and operation intents")
    public ApiResponse<OrderDetailResponse> getOrder(
            @PathVariable UUID orderId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(orchestrationService.getOrder(orderId), request);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Create an idempotent multi-item order with server-side validation and intent-backed stock reservation")
    public ResponseEntity<ApiResponse<OrderDetailResponse>> createOrder(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateOrderRequest body,
            HttpServletRequest request
    ) {
        OrderDetailResponse created = orchestrationService.createOrder(body, OrderSecurityActorExtractor.fromJwt(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(created, request));
    }

    @PostMapping("/{orderId}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Cancel an order and compensate by releasing active stock reservations")
    public ApiResponse<OrderDetailResponse> cancelOrder(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID orderId,
            @Valid @RequestBody(required = false) CancelOrderRequest body,
            HttpServletRequest request
    ) {
        String reason = body != null ? body.reason() : null;
        return responseFactory.ok(
                orchestrationService.cancelOrder(orderId, reason, OrderSecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/{orderId}/retry")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Recover an INVENTORY_FAILED, INVENTORY_PENDING, or CANCELLATION_PENDING order")
    public ApiResponse<OrderDetailResponse> retryOrder(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID orderId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                orchestrationService.retryOrder(orderId, OrderSecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/reconcile")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Execute an on-demand reconciliation sweep for retryable intents and expired reservations")
    public ApiResponse<ReconciliationSweepResponse> reconcileNow(HttpServletRequest request) {
        return responseFactory.ok(orchestrationService.reconcilePendingAndExpiredOrders(), request);
    }
}
