package com.orderflow.common.contract;

import java.util.Arrays;
import java.util.Optional;

/**
 * Canonical RBAC roles enforced across API Gateway, microservices, and Operations Console.
 */
public enum SecurityRole {

    ADMIN("Full platform, security, user, and operational administration"),
    OPERATIONS_MANAGER("Order, warehouse, incident, and operational event management"),
    INVENTORY_MANAGER("Warehouse and stock control operations"),
    FINANCE_MANAGER("Payment, settlement, and transaction ledger operations"),
    VIEWER("Read-only operational visibility");

    private final String description;

    SecurityRole(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }

    public String authority() {
        return "ROLE_" + name();
    }

    public static Optional<SecurityRole> fromString(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String normalized = value.trim().toUpperCase();
        if (normalized.startsWith("ROLE_")) {
            normalized = normalized.substring(5);
        }
        String finalNormalized = normalized;
        return Arrays.stream(values())
                .filter(role -> role.name().equals(finalNormalized))
                .findFirst();
    }
}
