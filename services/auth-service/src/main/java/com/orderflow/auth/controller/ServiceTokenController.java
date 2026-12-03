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
        String requestedId = request.clientId().trim();
        String clientIp = httpRequest.getRemoteAddr();
        String userAgent = httpRequest.getHeader("User-Agent");

        RegisteredClient matched = resolveClient(
                requestedId,
                authProperties.getServiceClient(),
                List.of(SecurityConstants.SCOPE_INVENTORY_ORCHESTRATION, SecurityConstants.SCOPE_ORDER_ORCHESTRATION)
        );
        if (matched == null) {
            matched = resolveClient(
                    requestedId,
                    authProperties.getPaymentServiceClient(),
                    List.of(SecurityConstants.SCOPE_PAYMENT_ORCHESTRATION)
            );
        }

        if (matched == null) {
            auditService.record(
                    "SERVICE_TOKEN_REJECTED", null, requestedId, null, null,
                    "FAILED", "Unknown or unconfigured service client", clientIp, userAgent
            );
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Invalid service client credentials");
        }

        String expectedSecret = matched.props().getClientSecret();
        if (expectedSecret == null || expectedSecret.isBlank()) {
            auditService.record(
                    "SERVICE_TOKEN_REJECTED", null, requestedId, null, null,
                    "FAILED", "Service-to-service client secret is not configured", clientIp, userAgent
            );
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Service-to-service credentials unavailable");
        }

        boolean secretMatch = MessageDigest.isEqual(
                expectedSecret.getBytes(StandardCharsets.UTF_8),
                request.clientSecret().getBytes(StandardCharsets.UTF_8)
        );
        if (!secretMatch) {
            auditService.record(
                    "SERVICE_TOKEN_REJECTED", null, requestedId, null, null,
                    "FAILED", "Invalid service client credentials", clientIp, userAgent
            );
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Invalid service client credentials");
        }

        long ttl = matched.props().getTokenTtlSeconds();
        String token = jwtIssuanceService.issueServiceToken(matched.props().getClientId(), matched.scopes(), ttl, Instant.now());

        auditService.record(
                "SERVICE_TOKEN_ISSUED", null, matched.props().getClientId() + "@internal.orderflow.local", null, null,
                "SUCCESS", "Issued least-privilege internal service token", clientIp, userAgent
        );
        return responseFactory.ok(new ServiceTokenResponse("Bearer", token, ttl, matched.scopes()), httpRequest);
    }

    private RegisteredClient resolveClient(
            String requestedId,
            AuthSecurityProperties.ServiceClientProperties candidate,
            List<String> scopes
    ) {
        if (candidate == null || candidate.getClientId() == null || candidate.getClientId().isBlank()) {
            return null;
        }
        boolean idMatch = MessageDigest.isEqual(
                candidate.getClientId().getBytes(StandardCharsets.UTF_8),
                requestedId.getBytes(StandardCharsets.UTF_8)
        );
        return idMatch ? new RegisteredClient(candidate, scopes) : null;
    }

    private record RegisteredClient(AuthSecurityProperties.ServiceClientProperties props, List<String> scopes) {
    }
}
