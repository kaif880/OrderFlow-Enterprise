package com.orderflow.order.client;

import com.orderflow.common.contract.ErrorCode;

public class InventoryClientException extends RuntimeException {

    public enum FailureCategory {
        TERMINAL_NOT_FOUND,
        TERMINAL_INSUFFICIENT_STOCK,
        TERMINAL_CONFLICT,
        TERMINAL_VALIDATION,
        TERMINAL_AUTH,
        TRANSIENT_UNAVAILABLE
    }

    private final FailureCategory category;
    private final ErrorCode errorCode;
    private final Integer httpStatus;
    private final boolean circuitBreakerOpen;

    public InventoryClientException(
            FailureCategory category,
            ErrorCode errorCode,
            Integer httpStatus,
            String message
    ) {
        this(category, errorCode, httpStatus, message, null, false);
    }

    public InventoryClientException(
            FailureCategory category,
            ErrorCode errorCode,
            Integer httpStatus,
            String message,
            Throwable cause
    ) {
        this(category, errorCode, httpStatus, message, cause, false);
    }

    public InventoryClientException(
            FailureCategory category,
            ErrorCode errorCode,
            Integer httpStatus,
            String message,
            Throwable cause,
            boolean circuitBreakerOpen
    ) {
        super(message, cause);
        this.category = category;
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
        this.circuitBreakerOpen = circuitBreakerOpen;
    }

    public FailureCategory getCategory() { return category; }
    public ErrorCode getErrorCode() { return errorCode; }
    public Integer getHttpStatus() { return httpStatus; }
    public boolean isCircuitBreakerOpen() { return circuitBreakerOpen; }
    public boolean isRetryable() { return category == FailureCategory.TRANSIENT_UNAVAILABLE && !circuitBreakerOpen; }
}
