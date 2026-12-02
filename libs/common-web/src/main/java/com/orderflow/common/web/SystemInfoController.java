package com.orderflow.common.web;

import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.contract.ServiceSystemInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exposes authenticated runtime metadata and verified JWT security context for OrderFlow Servlet services.
 */
@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/system")
@Tag(name = "System", description = "Service runtime metadata and operational readiness")
public class SystemInfoController {

    private final ServiceMetadataProperties metadata;
    private final Environment environment;
    private final ServerProperties serverProperties;
    private final ApiResponseFactory responseFactory;

    public SystemInfoController(
            ServiceMetadataProperties metadata,
            Environment environment,
            ServerProperties serverProperties,
            ApiResponseFactory responseFactory
    ) {
        this.metadata = metadata;
        this.environment = environment;
        this.serverProperties = serverProperties;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/info")
    @Operation(summary = "Get service runtime metadata", description = "Returns real active profiles, port, JVM version, and implemented capabilities")
    public ApiResponse<ServiceSystemInfo> getSystemInfo(HttpServletRequest request) {
        List<String> profiles = Arrays.asList(environment.getActiveProfiles());
        Integer configuredPort = serverProperties.getPort();
        int port = configuredPort != null ? configuredPort : 8080;

        ServiceSystemInfo info = new ServiceSystemInfo(
                metadata.getId(),
                metadata.getDisplayName(),
                metadata.getPhase(),
                "OPERATIONAL",
                metadata.getVersion(),
                port,
                Runtime.version().toString(),
                profiles,
                metadata.getInfrastructureMode(),
                metadata.getCapabilities(),
                Instant.now()
        );
        return responseFactory.ok(info, request);
    }

    @GetMapping("/security-context")
    @Operation(summary = "Inspect verified downstream security context", description = "Returns verified JWT subject, email, authorities, and confirms untrusted identity headers are stripped")
    public ApiResponse<Map<String, Object>> getSecurityContext(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("service", metadata.getId());
        payload.put("authenticated", authentication != null && authentication.isAuthenticated());
        payload.put("authorities", authentication == null
                ? List.of()
                : authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList());
        payload.put("spoofedHeaderPresent", request.getHeader("X-User-Roles") != null);

        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            payload.put("subject", jwt.getSubject());
            payload.put("email", jwt.getClaimAsString(SecurityConstants.CLAIM_EMAIL));
            payload.put("sessionId", jwt.getClaimAsString(SecurityConstants.CLAIM_SESSION_ID));
        }
        return responseFactory.ok(payload, request);
    }
}
