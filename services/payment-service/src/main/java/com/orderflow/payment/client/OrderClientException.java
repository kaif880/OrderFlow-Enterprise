package com.orderflow.payment.client;

import com.orderflow.common.contract.ErrorCode;

public class OrderClientException extends RuntimeException {

    public enum FailureCategory {
        TERMINAL_NOT_FOUND(false),
        TERMINAL_VALIDATION(false),
        TERMINAL_AUTH(false),
        TERMINAL_CONFLICT(false),
        TRANSIENT_UNAVAILABLE(true);

        private final boolean retryable;

        FailureCategory(boolean retryable) {
            this.retryable = retryable;
        }

        public boolean isRetryable() {
            return retryable;
        }
    }

    private final FailureCategory category;
    private final ErrorCode errorCode;
    private final int httpStatus;
    private final boolean circuitBreakerOpen;

    public OrderClientException(FailureCategory category, ErrorCode errorCode, int httpStatus, String message) {
        this(category, errorCode, httpStatus, message, null, false);
    }

    public OrderClientException(FailureCategory category, ErrorCode errorCode, int httpStatus, String message, Throwable cause) {
        this(category, errorCode, httpStatus, message, cause, false);
    }

    public OrderClientException(
            FailureCategory category,
            ErrorCode errorCode,
            int httpStatus,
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
    public int getHttpStatus() { return httpStatus; }
    public boolean isCircuitBreakerOpen() { return circuitBreakerOpen; }
    public boolean isRetryable() { return category.isRetryable() && !circuitBreakerOpen; }
}
