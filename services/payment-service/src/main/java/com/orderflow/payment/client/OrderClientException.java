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

    public OrderClientException(FailureCategory category, ErrorCode errorCode, int httpStatus, String message) {
        super(message);
        this.category = category;
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public OrderClientException(FailureCategory category, ErrorCode errorCode, int httpStatus, String message, Throwable cause) {
        super(message, cause);
        this.category = category;
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public FailureCategory getCategory() { return category; }
    public ErrorCode getErrorCode() { return errorCode; }
    public int getHttpStatus() { return httpStatus; }
    public boolean isRetryable() { return category.isRetryable(); }
}
