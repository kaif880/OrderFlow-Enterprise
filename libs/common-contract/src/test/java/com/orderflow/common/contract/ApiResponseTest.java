package com.orderflow.common.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApiResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void okResponseContainsDataAndMetaWithoutError() throws Exception {
        ResponseMeta meta = ResponseMeta.now("corr-123", "order-service", "0.1.0-SNAPSHOT", "/api/v1/system/info");
        ApiResponse<String> response = ApiResponse.ok("ready", meta);

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isEqualTo("ready");
        assertThat(response.error()).isNull();
        assertThat(response.meta().correlationId()).isEqualTo("corr-123");

        String json = objectMapper.writeValueAsString(response);
        assertThat(json).contains("\"success\":true").doesNotContain("\"error\"");
    }

    @Test
    void failureResponseContainsStructuredErrorAndFieldDetails() {
        ResponseMeta meta = ResponseMeta.now("corr-456", "inventory-service", "0.1.0-SNAPSHOT", "/api/v1/test");
        ApiError error = ApiError.validation(
                "Validation failed",
                List.of(new FieldErrorDetail("sku", "must not be blank", ""))
        );
        ApiResponse<Void> response = ApiResponse.failure(error, meta);

        assertThat(response.success()).isFalse();
        assertThat(response.data()).isNull();
        assertThat(response.error().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(response.error().fieldErrors()).hasSize(1);
    }

    @Test
    void businessExceptionCarriesErrorCodeAndDetails() {
        BusinessException exception = new BusinessException(
                ErrorCode.NOT_IMPLEMENTED,
                "Order endpoints begin in Phase 2",
                "Phase 1 foundation only"
        );

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOT_IMPLEMENTED);
        assertThat(exception.getErrorCode().getHttpStatus()).isEqualTo(501);
        assertThat(exception.getDetails()).isEqualTo("Phase 1 foundation only");
    }
}
