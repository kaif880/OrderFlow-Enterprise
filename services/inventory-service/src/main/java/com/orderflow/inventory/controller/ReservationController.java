package com.orderflow.inventory.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.inventory.domain.ReservationStatus;
import com.orderflow.inventory.dto.InventoryDtos.ExpirationSweepResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReservationActionRequest;
import com.orderflow.inventory.dto.InventoryDtos.ReservationResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReserveStockRequest;
import com.orderflow.inventory.service.ReservationService;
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
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/inventory/reservations")
@Tag(name = "Stock Reservations", description = "Idempotent pessimistic-locked stock reservations, confirmations, releases, and TTL expiration")
public class ReservationController {

    private final ReservationService reservationService;
    private final ApiResponseFactory responseFactory;

    public ReservationController(ReservationService reservationService, ApiResponseFactory responseFactory) {
        this.reservationService = reservationService;
        this.responseFactory = responseFactory;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "List stock reservations with status, product, warehouse, and search filters")
    public ApiResponse<PageResponse<ReservationResponse>> listReservations(
            @RequestParam(required = false) ReservationStatus status,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                reservationService.listReservations(status, productId, warehouseId, search, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/{reservationId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER') or hasAuthority('SCOPE_INVENTORY_ORCHESTRATION')")
    @Operation(summary = "Get stock reservation details")
    public ApiResponse<ReservationResponse> getReservation(
            @PathVariable UUID reservationId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(reservationService.getReservation(reservationId), request);
    }

    @GetMapping("/by-key/{idempotencyKey}")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER') or hasAuthority('SCOPE_INVENTORY_ORCHESTRATION')")
    @Operation(summary = "Look up a stock reservation by idempotency key for reconciliation")
    public ApiResponse<ReservationResponse> getReservationByKey(
            @PathVariable String idempotencyKey,
            HttpServletRequest request
    ) {
        return responseFactory.ok(reservationService.getReservationByIdempotencyKey(idempotencyKey), request);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER') or hasAuthority('SCOPE_INVENTORY_ORCHESTRATION')")
    @Operation(summary = "Idempotently reserve stock for an explicit warehouse with row-level locking")
    public ResponseEntity<ApiResponse<ReservationResponse>> reserve(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ReserveStockRequest body,
            HttpServletRequest request
    ) {
        ReservationResponse response = reservationService.reserve(body, SecurityActorExtractor.fromJwt(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(response, request));
    }

    @PostMapping("/{reservationId}/confirm")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER') or hasAuthority('SCOPE_INVENTORY_ORCHESTRATION')")
    @Operation(summary = "Confirm a RESERVED reservation and permanently deduct on-hand and reserved quantities")
    public ApiResponse<ReservationResponse> confirm(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reservationId,
            @RequestBody(required = false) ReservationActionRequest body,
            HttpServletRequest request
    ) {
        String reason = body != null ? body.reason() : null;
        return responseFactory.ok(
                reservationService.confirm(reservationId, reason, SecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/{reservationId}/release")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER') or hasAuthority('SCOPE_INVENTORY_ORCHESTRATION')")
    @Operation(summary = "Release a RESERVED reservation back into available warehouse stock")
    public ApiResponse<ReservationResponse> release(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reservationId,
            @RequestBody(required = false) ReservationActionRequest body,
            HttpServletRequest request
    ) {
        String reason = body != null ? body.reason() : null;
        return responseFactory.ok(
                reservationService.release(reservationId, reason, SecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/{reservationId}/reverse-confirmation")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER') or hasAuthority('SCOPE_INVENTORY_ORCHESTRATION')")
    @Operation(summary = "Compensate by reversing a previously confirmed stock reservation back into available on-hand inventory")
    public ApiResponse<ReservationResponse> reverseConfirmation(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reservationId,
            @RequestBody(required = false) ReservationActionRequest body,
            HttpServletRequest request
    ) {
        String reason = body != null ? body.reason() : null;
        return responseFactory.ok(
                reservationService.reverseConfirmation(reservationId, reason, SecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/expire-due")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Trigger an on-demand expiration sweep for overdue reservations")
    public ApiResponse<ExpirationSweepResponse> expireDue(HttpServletRequest request) {
        return responseFactory.ok(reservationService.expireDueReservations(), request);
    }
}
