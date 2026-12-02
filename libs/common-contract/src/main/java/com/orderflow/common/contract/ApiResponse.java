package com.orderflow.common.contract;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Canonical API response envelope used across OrderFlow Enterprise HTTP endpoints.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
        boolean success,
        T data,
        ApiError error,
        ResponseMeta meta
) {
    public static <T> ApiResponse<T> ok(T data, ResponseMeta meta) {
        return new ApiResponse<>(true, data, null, meta);
    }

    public static ApiResponse<Void> failure(ApiError error, ResponseMeta meta) {
        return new ApiResponse<>(false, null, error, meta);
    }
}
