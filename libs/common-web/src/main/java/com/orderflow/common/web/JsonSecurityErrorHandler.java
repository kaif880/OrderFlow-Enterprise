package com.orderflow.common.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.common.contract.ApiError;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Writes standard {@link ApiResponse} JSON error envelopes for Spring Security 401/403 responses.
 */
public class JsonSecurityErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ObjectMapper objectMapper;
    private final ApiResponseFactory responseFactory;

    public JsonSecurityErrorHandler(ObjectMapper objectMapper, ApiResponseFactory responseFactory) {
        this.objectMapper = objectMapper;
        this.responseFactory = responseFactory;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException {
        writeError(request, response, HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED);
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException accessDeniedException
    ) throws IOException {
        writeError(request, response, HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN);
    }

    private void writeError(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            ErrorCode errorCode
    ) throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ApiResponse<Void> payload = responseFactory.failure(
                ApiError.of(errorCode, errorCode.getDefaultMessage()),
                request
        );
        objectMapper.writeValue(response.getWriter(), payload);
    }
}
