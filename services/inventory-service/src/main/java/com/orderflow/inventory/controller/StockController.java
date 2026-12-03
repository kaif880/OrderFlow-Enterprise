package com.orderflow.inventory.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.inventory.domain.MovementType;
import com.orderflow.inventory.dto.InventoryDtos.AdjustStockRequest;
import com.orderflow.inventory.dto.InventoryDtos.InventoryStockResponse;
import com.orderflow.inventory.dto.InventoryDtos.InventorySummaryResponse;
import com.orderflow.inventory.dto.InventoryDtos.ReceiveStockRequest;
import com.orderflow.inventory.dto.InventoryDtos.StockMovementResponse;
import com.orderflow.inventory.dto.InventoryDtos.StockTransferResponse;
import com.orderflow.inventory.dto.InventoryDtos.TransferStockRequest;
import com.orderflow.inventory.service.StockOperationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/inventory")
@Tag(name = "Inventory Operations & Balances", description = "Stock receiving, adjustments, atomic transfers, KPI summaries, low-stock reports, and movement ledger")
public class StockController {

    private final StockOperationService stockOperationService;
    private final ApiResponseFactory responseFactory;

    public StockController(StockOperationService stockOperationService, ApiResponseFactory responseFactory) {
        this.stockOperationService = stockOperationService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "Get real-time multi-warehouse inventory KPI summary")
    public ApiResponse<InventorySummaryResponse> getSummary(HttpServletRequest request) {
        return responseFactory.ok(stockOperationService.getSummary(), request);
    }

    @GetMapping("/stock")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "Query inventory stock levels across products and warehouses")
    public ApiResponse<PageResponse<InventoryStockResponse>> listStock(
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean lowStockOnly,
            @RequestParam(defaultValue = "false") boolean outOfStockOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "availableQuantity") String sortBy,
            @RequestParam(defaultValue = "asc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                stockOperationService.listStock(
                        productId, warehouseId, search, lowStockOnly, outOfStockOnly, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/low-stock")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "Report stock balances at or below product reorder threshold")
    public ApiResponse<PageResponse<InventoryStockResponse>> listLowStock(
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request
    ) {
        return responseFactory.ok(stockOperationService.listLowStockReport(warehouseId, page, size), request);
    }

    @GetMapping("/movements")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "Query immutable inventory movement history")
    public ApiResponse<PageResponse<StockMovementResponse>> listMovements(
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) MovementType movementType,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "desc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                stockOperationService.listMovements(productId, warehouseId, movementType, search, page, size, sortDir),
                request
        );
    }

    @PostMapping("/stock/receive")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Receive positive inventory units into an active warehouse")
    public ApiResponse<InventoryStockResponse> receiveStock(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ReceiveStockRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                stockOperationService.receiveStock(body, SecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/stock/adjust")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Apply a positive or negative stock adjustment while preserving reserved/non-negative invariants")
    public ApiResponse<InventoryStockResponse> adjustStock(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody AdjustStockRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                stockOperationService.adjustStock(body, SecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }

    @PostMapping("/stock/transfer")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Atomically transfer available stock between warehouses using deadlock-safe locking")
    public ApiResponse<StockTransferResponse> transferStock(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody TransferStockRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                stockOperationService.transferStock(body, SecurityActorExtractor.fromJwt(jwt)),
                request
        );
    }
}
