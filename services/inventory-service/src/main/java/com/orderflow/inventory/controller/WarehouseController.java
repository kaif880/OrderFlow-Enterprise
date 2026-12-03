package com.orderflow.inventory.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.inventory.domain.WarehouseStatus;
import com.orderflow.inventory.dto.InventoryDtos.InventoryStockResponse;
import com.orderflow.inventory.dto.InventoryDtos.UpdateWarehouseStatusRequest;
import com.orderflow.inventory.dto.InventoryDtos.UpsertWarehouseRequest;
import com.orderflow.inventory.dto.InventoryDtos.WarehouseResponse;
import com.orderflow.inventory.service.WarehouseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/inventory/warehouses")
@Tag(name = "Warehouses", description = "Multi-warehouse topology, capacity, status transitions, and location inventory")
public class WarehouseController {

    private final WarehouseService warehouseService;
    private final ApiResponseFactory responseFactory;

    public WarehouseController(WarehouseService warehouseService, ApiResponseFactory responseFactory) {
        this.warehouseService = warehouseService;
        this.responseFactory = responseFactory;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "List warehouses with search, status/region filters, sorting, and pagination")
    public ApiResponse<PageResponse<WarehouseResponse>> listWarehouses(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) WarehouseStatus status,
            @RequestParam(required = false) String region,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "code") String sortBy,
            @RequestParam(defaultValue = "asc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                warehouseService.listWarehouses(search, status, region, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/{warehouseId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER') or hasAuthority('SCOPE_INVENTORY_ORCHESTRATION')")
    @Operation(summary = "Get warehouse details")
    public ApiResponse<WarehouseResponse> getWarehouse(
            @PathVariable UUID warehouseId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(warehouseService.getWarehouse(warehouseId), request);
    }

    @GetMapping("/{warehouseId}/stock")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "Get product stock breakdown for a specific warehouse")
    public ApiResponse<PageResponse<InventoryStockResponse>> getWarehouseStock(
            @PathVariable UUID warehouseId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean lowStockOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "availableQuantity") String sortBy,
            @RequestParam(defaultValue = "asc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                warehouseService.getWarehouseInventory(warehouseId, search, lowStockOnly, page, size, sortBy, sortDir),
                request
        );
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Create a fulfillment warehouse")
    public ResponseEntity<ApiResponse<WarehouseResponse>> createWarehouse(
            @Valid @RequestBody UpsertWarehouseRequest body,
            HttpServletRequest request
    ) {
        WarehouseResponse created = warehouseService.createWarehouse(body);
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(created, request));
    }

    @PutMapping("/{warehouseId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Update warehouse details and capacity")
    public ApiResponse<WarehouseResponse> updateWarehouse(
            @PathVariable UUID warehouseId,
            @Valid @RequestBody UpsertWarehouseRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(warehouseService.updateWarehouse(warehouseId, body), request);
    }

    @PatchMapping("/{warehouseId}/status")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Transition warehouse operational status (blocks unsafe deactivation with active reservations)")
    public ApiResponse<WarehouseResponse> updateWarehouseStatus(
            @PathVariable UUID warehouseId,
            @Valid @RequestBody UpdateWarehouseStatusRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(warehouseService.updateWarehouseStatus(warehouseId, body.status()), request);
    }
}
