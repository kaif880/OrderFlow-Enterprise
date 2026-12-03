package com.orderflow.inventory.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.inventory.dto.InventoryDtos.CategoryResponse;
import com.orderflow.inventory.dto.InventoryDtos.ProductResponse;
import com.orderflow.inventory.dto.InventoryDtos.UpsertCategoryRequest;
import com.orderflow.inventory.dto.InventoryDtos.UpsertProductRequest;
import com.orderflow.inventory.service.CatalogService;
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
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/inventory")
@Tag(name = "Product Catalog & Categories", description = "SKU catalog, category directory, pricing, reorder thresholds, and status management")
public class CatalogController {

    private final CatalogService catalogService;
    private final ApiResponseFactory responseFactory;

    public CatalogController(CatalogService catalogService, ApiResponseFactory responseFactory) {
        this.catalogService = catalogService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/categories")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "List product categories with search, filter, sort, and pagination")
    public ApiResponse<PageResponse<CategoryResponse>> listCategories(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "name") String sortBy,
            @RequestParam(defaultValue = "asc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(catalogService.listCategories(search, active, page, size, sortBy, sortDir), request);
    }

    @PostMapping("/categories")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Create a product category")
    public ResponseEntity<ApiResponse<CategoryResponse>> createCategory(
            @Valid @RequestBody UpsertCategoryRequest body,
            HttpServletRequest request
    ) {
        CategoryResponse created = catalogService.createCategory(body);
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(created, request));
    }

    @PutMapping("/categories/{categoryId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Update an existing product category")
    public ApiResponse<CategoryResponse> updateCategory(
            @PathVariable UUID categoryId,
            @Valid @RequestBody UpsertCategoryRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(catalogService.updateCategory(categoryId, body), request);
    }

    @GetMapping("/products")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "List products with SKU/name search, category/active filters, sorting, and pagination")
    public ApiResponse<PageResponse<ProductResponse>> listProducts(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                catalogService.listProducts(search, categoryId, active, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/products/{productId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'FINANCE_MANAGER', 'VIEWER') or hasAuthority('SCOPE_INVENTORY_ORCHESTRATION')")
    @Operation(summary = "Get product details by ID")
    public ApiResponse<ProductResponse> getProduct(
            @PathVariable UUID productId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(catalogService.getProduct(productId), request);
    }

    @PostMapping("/products")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Create a catalog product with unique SKU")
    public ResponseEntity<ApiResponse<ProductResponse>> createProduct(
            @Valid @RequestBody UpsertProductRequest body,
            HttpServletRequest request
    ) {
        ProductResponse created = catalogService.createProduct(body);
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(created, request));
    }

    @PutMapping("/products/{productId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Update product details, category, price, or reorder threshold")
    public ApiResponse<ProductResponse> updateProduct(
            @PathVariable UUID productId,
            @Valid @RequestBody UpsertProductRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(catalogService.updateProduct(productId, body), request);
    }

    @PatchMapping("/products/{productId}/activate")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Activate a product in catalog")
    public ApiResponse<ProductResponse> activateProduct(
            @PathVariable UUID productId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(catalogService.setProductActive(productId, true), request);
    }

    @PatchMapping("/products/{productId}/deactivate")
    @PreAuthorize("hasAnyRole('ADMIN', 'INVENTORY_MANAGER')")
    @Operation(summary = "Deactivate a product in catalog")
    public ApiResponse<ProductResponse> deactivateProduct(
            @PathVariable UUID productId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(catalogService.setProductActive(productId, false), request);
    }
}
