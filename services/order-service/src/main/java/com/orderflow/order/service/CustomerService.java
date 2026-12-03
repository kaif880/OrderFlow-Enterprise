package com.orderflow.order.service;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.PageResponse;
import com.orderflow.order.domain.Customer;
import com.orderflow.order.dto.OrderDtos.CustomerResponse;
import com.orderflow.order.dto.OrderDtos.UpsertCustomerRequest;
import com.orderflow.order.repository.CustomerRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class CustomerService {

    private static final Set<String> SORT_FIELDS = Set.of("customerCode", "fullName", "email", "createdAt", "updatedAt");

    private final CustomerRepository customerRepository;

    public CustomerService(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<CustomerResponse> listCustomers(
            String search,
            Boolean active,
            int page,
            int size,
            String sortBy,
            String sortDir
    ) {
        Pageable pageable = OrderMappers.buildPageable(page, size, sortBy, sortDir, SORT_FIELDS, "createdAt");
        return OrderMappers.toPage(
                customerRepository.search(OrderMappers.normalizeLikePattern(search), active, pageable),
                OrderMappers::toCustomer
        );
    }

    @Transactional(readOnly = true)
    public CustomerResponse getCustomer(UUID customerId) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Customer not found"));
        return OrderMappers.toCustomer(customer);
    }

    @Transactional
    public CustomerResponse createCustomer(UpsertCustomerRequest request) {
        String code = request.customerCode().trim().toUpperCase(Locale.ROOT);
        String email = request.email().trim().toLowerCase(Locale.ROOT);

        if (customerRepository.existsByCustomerCodeIgnoreCase(code)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Customer code already exists: " + code);
        }
        if (customerRepository.existsByEmailIgnoreCase(email)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Customer email already exists: " + email);
        }

        Customer saved = customerRepository.save(new Customer(
                code,
                request.fullName().trim(),
                email,
                trimOrNull(request.phone()),
                trimOrNull(request.companyName()),
                trimOrNull(request.shippingAddress()),
                trimOrNull(request.billingAddress()),
                request.active() == null || request.active()
        ));
        return OrderMappers.toCustomer(saved);
    }

    @Transactional
    public CustomerResponse updateCustomer(UUID customerId, UpsertCustomerRequest request) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Customer not found"));
        String code = request.customerCode().trim().toUpperCase(Locale.ROOT);
        String email = request.email().trim().toLowerCase(Locale.ROOT);

        if (customerRepository.existsByCustomerCodeIgnoreCaseAndIdNot(code, customerId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Customer code already exists: " + code);
        }
        if (customerRepository.existsByEmailIgnoreCaseAndIdNot(email, customerId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Customer email already exists: " + email);
        }

        customer.updateDetails(
                code,
                request.fullName().trim(),
                email,
                trimOrNull(request.phone()),
                trimOrNull(request.companyName()),
                trimOrNull(request.shippingAddress()),
                trimOrNull(request.billingAddress()),
                request.active()
        );
        return OrderMappers.toCustomer(customerRepository.save(customer));
    }

    @Transactional
    public CustomerResponse setCustomerActive(UUID customerId, boolean active) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Customer not found"));
        customer.setActive(active);
        return OrderMappers.toCustomer(customerRepository.save(customer));
    }

    private static String trimOrNull(String val) {
        if (val == null || val.isBlank()) {
            return null;
        }
        return val.trim();
    }
}
