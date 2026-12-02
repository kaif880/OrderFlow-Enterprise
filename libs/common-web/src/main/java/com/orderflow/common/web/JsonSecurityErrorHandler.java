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
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Writes standard {@link ApiResponse} JSON error envelopes for Spring Security 401, 403, and 503 responses.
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
        if (authException instanceof OAuth2AuthenticationException oauthEx
                && "revocation_unavailable".equals(oauthEx.getError().getErrorCode())) {
            writeError(
                    request,
                    response,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCode.DOWNSTREAM_UNAVAILABLE,
                    "Token revocation verification store unavailable; failing closed"
            );
            return;
        }
        writeError(request, response, HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED, null);
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException accessDeniedException
    ) throws IOException {
        writeError(request, response, HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, null);
    }

    private void writeError(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            ErrorCode errorCode,
            String details
    ) throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ApiResponse<Void> payload = responseFactory.failure(
                ApiError.of(errorCode, errorCode.getDefaultMessage(), details),
                request
        );
        objectMapper.writeValue(response.getWriter(), payload);
    }
}
