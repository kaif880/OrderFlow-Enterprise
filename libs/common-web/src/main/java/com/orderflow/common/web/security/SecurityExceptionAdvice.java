package com.orderflow.common.web.security;

import com.orderflow.common.contract.ApiError;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.web.ApiResponseFactory;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Ensures method-level {@code @PreAuthorize} denials return canonical 403/401 envelopes
 * rather than falling through to {@code GlobalExceptionHandler.handleUnhandledException}.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({AccessDeniedException.class, AuthenticationException.class})
public class SecurityExceptionAdvice {

    private final ApiResponseFactory responseFactory;

    public SecurityExceptionAdvice(ApiResponseFactory responseFactory) {
        this.responseFactory = responseFactory;
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request
    ) {
        ApiError error = ApiError.of(ErrorCode.FORBIDDEN, ErrorCode.FORBIDDEN.getDefaultMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(responseFactory.failure(error, request));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiResponse<Void>> handleAuthenticationException(
            AuthenticationException ex,
            HttpServletRequest request
    ) {
        ApiError error = ApiError.of(ErrorCode.UNAUTHORIZED, ErrorCode.UNAUTHORIZED.getDefaultMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(responseFactory.failure(error, request));
    }
}
