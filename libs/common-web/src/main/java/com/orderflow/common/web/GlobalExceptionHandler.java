package com.orderflow.common.web;

import com.orderflow.common.contract.ApiError;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.FieldErrorDetail;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;

/**
 * Global exception handler returning consistent {@link ApiResponse} error envelopes without leaking internals.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ApiResponseFactory responseFactory;

    public GlobalExceptionHandler(ApiResponseFactory responseFactory) {
        this.responseFactory = responseFactory;
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(
            BusinessException ex,
            HttpServletRequest request
    ) {
        ErrorCode code = ex.getErrorCode();
        ApiError error = ApiError.of(code, ex.getMessage(), ex.getDetails());
        log.warn("Business exception [code={}, path={}]: {}", code.name(), request.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(code.getHttpStatus())
                .body(responseFactory.failure(error, request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(
            MethodArgumentNotValidException ex,
            HttpServletRequest request
    ) {
        List<FieldErrorDetail> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(this::toFieldErrorDetail)
                .toList();
        ApiError error = ApiError.validation(ErrorCode.VALIDATION_ERROR.getDefaultMessage(), fieldErrors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(responseFactory.failure(error, request));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(
            ConstraintViolationException ex,
            HttpServletRequest request
    ) {
        List<FieldErrorDetail> fieldErrors = ex.getConstraintViolations().stream()
                .map(v -> new FieldErrorDetail(v.getPropertyPath().toString(), v.getMessage(), v.getInvalidValue()))
                .toList();
        ApiError error = ApiError.validation(ErrorCode.VALIDATION_ERROR.getDefaultMessage(), fieldErrors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(responseFactory.failure(error, request));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleMalformedPayload(
            HttpMessageNotReadableException ex,
            HttpServletRequest request
    ) {
        ApiError error = ApiError.of(ErrorCode.MALFORMED_REQUEST, ErrorCode.MALFORMED_REQUEST.getDefaultMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(responseFactory.failure(error, request));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResourceFound(
            NoResourceFoundException ex,
            HttpServletRequest request
    ) {
        ApiError error = ApiError.of(
                ErrorCode.RESOURCE_NOT_FOUND,
                "Endpoint or resource not found",
                "Path " + request.getRequestURI() + " is not implemented in this phase"
        );
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(responseFactory.failure(error, request));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnhandledException(
            Exception ex,
            HttpServletRequest request
    ) {
        log.error("Unhandled exception at path={}", request.getRequestURI(), ex);
        ApiError error = ApiError.of(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.getDefaultMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(responseFactory.failure(error, request));
    }

    private FieldErrorDetail toFieldErrorDetail(FieldError fieldError) {
        return new FieldErrorDetail(
                fieldError.getField(),
                fieldError.getDefaultMessage(),
                fieldError.getRejectedValue()
        );
    }
}
