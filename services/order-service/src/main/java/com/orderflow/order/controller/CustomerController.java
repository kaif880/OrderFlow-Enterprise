package com.orderflow.order.controller;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.common.web.ApiResponseFactory;
import com.orderflow.order.dto.OrderDtos.CustomerResponse;
import com.orderflow.order.dto.OrderDtos.UpsertCustomerRequest;
import com.orderflow.order.service.CustomerService;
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
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/orders/customers")
@Tag(name = "Order Customers", description = "Enterprise customer directory and status controls for order fulfillment")
public class CustomerController {

    private final CustomerService customerService;
    private final ApiResponseFactory responseFactory;

    public CustomerController(CustomerService customerService, ApiResponseFactory responseFactory) {
        this.customerService = customerService;
        this.responseFactory = responseFactory;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "List customers with search, active filter, sorting, and pagination")
    public ApiResponse<PageResponse<CustomerResponse>> listCustomers(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            HttpServletRequest request
    ) {
        return responseFactory.ok(
                customerService.listCustomers(search, active, page, size, sortBy, sortDir),
                request
        );
    }

    @GetMapping("/{customerId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER', 'INVENTORY_MANAGER', 'FINANCE_MANAGER', 'VIEWER')")
    @Operation(summary = "Get customer details by ID")
    public ApiResponse<CustomerResponse> getCustomer(
            @PathVariable UUID customerId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(customerService.getCustomer(customerId), request);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Create an enterprise customer profile")
    public ResponseEntity<ApiResponse<CustomerResponse>> createCustomer(
            @Valid @RequestBody UpsertCustomerRequest body,
            HttpServletRequest request
    ) {
        CustomerResponse created = customerService.createCustomer(body);
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(created, request));
    }

    @PutMapping("/{customerId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Update an enterprise customer profile")
    public ApiResponse<CustomerResponse> updateCustomer(
            @PathVariable UUID customerId,
            @Valid @RequestBody UpsertCustomerRequest body,
            HttpServletRequest request
    ) {
        return responseFactory.ok(customerService.updateCustomer(customerId, body), request);
    }

    @PatchMapping("/{customerId}/activate")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Activate customer profile")
    public ApiResponse<CustomerResponse> activateCustomer(
            @PathVariable UUID customerId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(customerService.setCustomerActive(customerId, true), request);
    }

    @PatchMapping("/{customerId}/deactivate")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATIONS_MANAGER')")
    @Operation(summary = "Deactivate customer profile")
    public ApiResponse<CustomerResponse> deactivateCustomer(
            @PathVariable UUID customerId,
            HttpServletRequest request
    ) {
        return responseFactory.ok(customerService.setCustomerActive(customerId, false), request);
    }
}
