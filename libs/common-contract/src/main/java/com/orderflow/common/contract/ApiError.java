package com.orderflow.common.contract;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Standard error payload inside {@link ApiResponse}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(
        String code,
        String message,
        String details,
        List<FieldErrorDetail> fieldErrors
) {
    public static ApiError of(ErrorCode errorCode, String message) {
        return new ApiError(errorCode.name(), message, null, null);
    }

    public static ApiError of(ErrorCode errorCode, String message, String details) {
        return new ApiError(errorCode.name(), message, details, null);
    }

    public static ApiError validation(String message, List<FieldErrorDetail> fieldErrors) {
        return new ApiError(ErrorCode.VALIDATION_ERROR.name(), message, null, fieldErrors);
    }
}
