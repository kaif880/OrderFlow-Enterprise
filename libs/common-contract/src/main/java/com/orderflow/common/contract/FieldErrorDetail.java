package com.orderflow.common.contract;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Structured validation detail for an individual request field or parameter.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FieldErrorDetail(
        String field,
        String message,
        Object rejectedValue
) {
}
