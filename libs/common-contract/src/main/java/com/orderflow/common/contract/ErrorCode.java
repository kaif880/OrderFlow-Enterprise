package com.orderflow.common.contract;

/**
 * Canonical machine-readable error codes returned across all OrderFlow APIs.
 */
public enum ErrorCode {

    VALIDATION_ERROR(400, "Request validation failed"),
    MALFORMED_REQUEST(400, "Request payload is malformed or unreadable"),
    UNAUTHORIZED(401, "Authentication is required to access this resource"),
    FORBIDDEN(403, "Insufficient permissions for this operation"),
    RESOURCE_NOT_FOUND(404, "Requested resource was not found"),
    CONFLICT(409, "Operation conflicts with current resource state"),
    INSUFFICIENT_STOCK(409, "Insufficient available inventory for requested quantity"),
    PAYMENT_DECLINED(402, "Payment was declined by the payment provider"),
    PAYMENT_FAILED(422, "Payment processing failed"),
    RATE_LIMIT_EXCEEDED(429, "Too many requests; please try again later"),
    NOT_IMPLEMENTED(501, "Capability is scheduled for a future implementation phase"),
    DOWNSTREAM_UNAVAILABLE(503, "Downstream service is currently unavailable"),
    INTERNAL_ERROR(500, "An unexpected internal error occurred");

    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
