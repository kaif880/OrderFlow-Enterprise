package com.orderflow.auth.controller;

import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.auth.dto.AuthDtos.AuthIssuedResult;
import com.orderflow.auth.dto.AuthDtos.ChangePasswordRequest;
import com.orderflow.auth.dto.AuthDtos.LoginRequest;
import com.orderflow.auth.dto.AuthDtos.TokenSessionResponse;
import com.orderflow.auth.dto.AuthDtos.UserProfileResponse;
import com.orderflow.auth.service.AuthService;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.web.ApiResponseFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/auth")
@Tag(name = "Authentication", description = "Login, RS256 token refresh rotation, logout, profile, and password rotation")
public class AuthController {

    private final AuthService authService;
    private final AuthSecurityProperties authProperties;
    private final ApiResponseFactory responseFactory;

    public AuthController(
            AuthService authService,
            AuthSecurityProperties authProperties,
            ApiResponseFactory responseFactory
    ) {
        this.authService = authService;
        this.authProperties = authProperties;
        this.responseFactory = responseFactory;
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate user and issue short-lived access token + HttpOnly refresh cookie")
    public ApiResponse<TokenSessionResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        AuthIssuedResult issued = authService.login(
                request, resolveClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        writeSessionCookies(httpResponse, issued.rawRefreshToken(), issued.csrfToken());
        return responseFactory.ok(issued.response(), httpRequest);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate refresh token cookie with CSRF verification and issue new access token")
    public ApiResponse<TokenSessionResponse> refresh(
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        String rawRefreshToken = readCookie(httpRequest, SecurityConstants.REFRESH_COOKIE_NAME);
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Missing refresh session cookie");
        }
        verifyDoubleSubmitCsrf(httpRequest);
        try {
            AuthIssuedResult issued = authService.refresh(
                    rawRefreshToken, resolveClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
            writeSessionCookies(httpResponse, issued.rawRefreshToken(), issued.csrfToken());
            return responseFactory.ok(issued.response(), httpRequest);
        } catch (BusinessException ex) {
            clearSessionCookies(httpResponse);
            throw ex;
        }
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke current session family and access token")
    public ApiResponse<Void> logout(
            @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        String rawRefreshToken = readCookie(httpRequest, SecurityConstants.REFRESH_COOKIE_NAME);
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            verifyDoubleSubmitCsrf(httpRequest);
        }
        authService.logout(rawRefreshToken, jwt, resolveClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        clearSessionCookies(httpResponse);
        return responseFactory.ok(null, httpRequest);
    }

    @PostMapping("/logout-all")
    @Operation(summary = "Revoke all active sessions for the authenticated user")
    public ApiResponse<Void> logoutAll(
            @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        authService.logoutAll(userId, jwt, resolveClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        clearSessionCookies(httpResponse);
        return responseFactory.ok(null, httpRequest);
    }

    @GetMapping("/me")
    @Operation(summary = "Get current authenticated user profile and authoritative roles")
    public ApiResponse<UserProfileResponse> me(
            @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest httpRequest
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return responseFactory.ok(authService.getCurrentUser(userId), httpRequest);
    }

    @PostMapping("/change-password")
    @Operation(summary = "Change authenticated user password and invalidate existing sessions")
    public ApiResponse<Void> changePassword(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ChangePasswordRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        authService.changePassword(
                userId, request, jwt, resolveClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        clearSessionCookies(httpResponse);
        return responseFactory.ok(null, httpRequest);
    }

    private void verifyDoubleSubmitCsrf(HttpServletRequest request) {
        String csrfCookie = readCookie(request, SecurityConstants.CSRF_COOKIE_NAME);
        String csrfHeader = request.getHeader(SecurityConstants.CSRF_HEADER_NAME);
        if (csrfCookie == null || csrfHeader == null || csrfCookie.isBlank() || csrfHeader.isBlank()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Missing CSRF verification token");
        }
        boolean matches = MessageDigest.isEqual(
                csrfCookie.getBytes(StandardCharsets.UTF_8),
                csrfHeader.trim().getBytes(StandardCharsets.UTF_8)
        );
        if (!matches) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Invalid CSRF verification token");
        }
    }

    private void writeSessionCookies(HttpServletResponse response, String rawRefreshToken, String csrfToken) {
        ResponseCookie refreshCookie = ResponseCookie.from(SecurityConstants.REFRESH_COOKIE_NAME, rawRefreshToken)
                .httpOnly(true)
                .secure(authProperties.isCookieSecure())
                .path(SecurityConstants.AUTH_COOKIE_PATH)
                .maxAge(authProperties.getRefreshTokenTtlSeconds())
                .sameSite(authProperties.getCookieSameSite())
                .build();

        ResponseCookie csrfCookie = ResponseCookie.from(SecurityConstants.CSRF_COOKIE_NAME, csrfToken)
                .httpOnly(false)
                .secure(authProperties.isCookieSecure())
                .path("/")
                .maxAge(authProperties.getRefreshTokenTtlSeconds())
                .sameSite(authProperties.getCookieSameSite())
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, csrfCookie.toString());
    }

    private void clearSessionCookies(HttpServletResponse response) {
        ResponseCookie refreshClear = ResponseCookie.from(SecurityConstants.REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(authProperties.isCookieSecure())
                .path(SecurityConstants.AUTH_COOKIE_PATH)
                .maxAge(0)
                .sameSite(authProperties.getCookieSameSite())
                .build();

        ResponseCookie csrfClear = ResponseCookie.from(SecurityConstants.CSRF_COOKIE_NAME, "")
                .httpOnly(false)
                .secure(authProperties.isCookieSecure())
                .path("/")
                .maxAge(0)
                .sameSite(authProperties.getCookieSameSite())
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, refreshClear.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, csrfClear.toString());
    }

    private String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr();
    }
}
