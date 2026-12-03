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

    public InventoryClientException(
            FailureCategory category,
            ErrorCode errorCode,
            Integer httpStatus,
            String message
    ) {
        super(message);
        this.category = category;
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public InventoryClientException(
            FailureCategory category,
            ErrorCode errorCode,
            Integer httpStatus,
            String message,
            Throwable cause
    ) {
        super(message, cause);
        this.category = category;
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public FailureCategory getCategory() { return category; }
    public ErrorCode getErrorCode() { return errorCode; }
    public Integer getHttpStatus() { return httpStatus; }
    public boolean isRetryable() { return category == FailureCategory.TRANSIENT_UNAVAILABLE; }
}
