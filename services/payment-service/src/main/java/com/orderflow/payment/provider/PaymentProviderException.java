package com.orderflow.payment.provider;

public class PaymentProviderException extends RuntimeException {

    public enum FailureType {
        TERMINAL_INSUFFICIENT_FUNDS(false, "INSUFFICIENT_FUNDS"),
        TERMINAL_DECLINED(false, "CARD_DECLINED"),
        TERMINAL_INVALID_STATE(false, "PROVIDER_INVALID_STATE"),
        TRANSIENT_TIMEOUT(true, "GATEWAY_TIMEOUT"),
        TRANSIENT_PROVIDER_FAILURE(true, "PROVIDER_UNAVAILABLE"),
        LOST_RESPONSE_UNCERTAIN(true, "RESPONSE_LOST");

        private final boolean retryable;
        private final String responseCode;

        FailureType(boolean retryable, String responseCode) {
            this.retryable = retryable;
            this.responseCode = responseCode;
        }

        public boolean isRetryable() {
            return retryable;
        }

        public String getResponseCode() {
            return responseCode;
        }
    }

    private final FailureType failureType;

    public PaymentProviderException(FailureType failureType, String message) {
        super(message);
        this.failureType = failureType;
    }

    public FailureType getFailureType() {
        return failureType;
    }

    public boolean isRetryable() {
        return failureType.isRetryable();
    }

    public String getResponseCode() {
        return failureType.getResponseCode();
    }
}
