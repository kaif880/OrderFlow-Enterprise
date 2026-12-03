package com.orderflow.auth.controller;

import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.auth.dto.AuthDtos.ServiceTokenRequest;
import com.orderflow.auth.dto.AuthDtos.ServiceTokenResponse;
import com.orderflow.auth.service.JwtIssuanceService;
import com.orderflow.auth.service.SecurityAuditService;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.web.ApiResponseFactory;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;

/**
 * Issues short-lived least-privilege RS256 service tokens for authenticated internal microservice calls.
 */
@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/auth/internal")
@Hidden
public class ServiceTokenController {

    private final AuthSecurityProperties authProperties;
    private final JwtIssuanceService jwtIssuanceService;
    private final SecurityAuditService auditService;
    private final ApiResponseFactory responseFactory;

    public ServiceTokenController(
            AuthSecurityProperties authProperties,
            JwtIssuanceService jwtIssuanceService,
            SecurityAuditService auditService,
            ApiResponseFactory responseFactory
    ) {
        this.authProperties = authProperties;
        this.jwtIssuanceService = jwtIssuanceService;
        this.auditService = auditService;
        this.responseFactory = responseFactory;
    }

    @PostMapping("/service-token")
    public ApiResponse<ServiceTokenResponse> issueServiceToken(
            @Valid @RequestBody ServiceTokenRequest request,
            HttpServletRequest httpRequest
    ) {
        AuthSecurityProperties.ServiceClientProperties configured = authProperties.getServiceClient();
        String expectedId = configured.getClientId();
        String expectedSecret = configured.getClientSecret();
        String clientIp = httpRequest.getRemoteAddr();
        String userAgent = httpRequest.getHeader("User-Agent");

        if (expectedId == null || expectedId.isBlank() || expectedSecret == null || expectedSecret.isBlank()) {
            auditService.record(
                    "SERVICE_TOKEN_REJECTED", null, request.clientId(), null, null,
                    "FAILED", "Service-to-service client secret is not configured", clientIp, userAgent
            );
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Service-to-service credentials unavailable");
        }

        boolean idMatch = MessageDigest.isEqual(
                expectedId.getBytes(StandardCharsets.UTF_8),
                request.clientId().trim().getBytes(StandardCharsets.UTF_8)
        );
        boolean secretMatch = MessageDigest.isEqual(
                expectedSecret.getBytes(StandardCharsets.UTF_8),
                request.clientSecret().getBytes(StandardCharsets.UTF_8)
        );
        if (!idMatch || !secretMatch) {
            auditService.record(
                    "SERVICE_TOKEN_REJECTED", null, request.clientId(), null, null,
                    "FAILED", "Invalid service client credentials", clientIp, userAgent
            );
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Invalid service client credentials");
        }

        List<String> grantedScopes = List.of(SecurityConstants.SCOPE_INVENTORY_ORCHESTRATION);
        long ttl = configured.getTokenTtlSeconds();
        String token = jwtIssuanceService.issueServiceToken(expectedId, grantedScopes, ttl, Instant.now());

        auditService.record(
                "SERVICE_TOKEN_ISSUED", null, expectedId + "@internal.orderflow.local", null, null,
                "SUCCESS", "Issued least-privilege internal service token", clientIp, userAgent
        );
        return responseFactory.ok(new ServiceTokenResponse("Bearer", token, ttl, grantedScopes), httpRequest);
    }
}
