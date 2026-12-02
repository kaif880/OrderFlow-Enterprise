package com.orderflow.auth.controller;

import com.orderflow.auth.dto.AuthDtos.CreateUserRequest;
import com.orderflow.auth.dto.AuthDtos.RoleResponse;
import com.orderflow.auth.dto.AuthDtos.SecurityAuditEventResponse;
import com.orderflow.auth.dto.AuthDtos.UpdateUserRolesRequest;
import com.orderflow.auth.dto.AuthDtos.UserProfileResponse;
import com.orderflow.auth.service.AdminUserService;
import com.orderflow.common.contract.ApiResponse;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.web.ApiResponseFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(CorrelationConstants.API_V1_PREFIX + "/auth/admin")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin Identity & RBAC", description = "Administrator-only user management, role assignments, and security audit logs")
public class AdminUserController {

    private final AdminUserService adminUserService;
    private final ApiResponseFactory responseFactory;

    public AdminUserController(AdminUserService adminUserService, ApiResponseFactory responseFactory) {
        this.adminUserService = adminUserService;
        this.responseFactory = responseFactory;
    }

    @GetMapping("/users")
    @Operation(summary = "List all user accounts and roles")
    public ApiResponse<List<UserProfileResponse>> listUsers(HttpServletRequest request) {
        return responseFactory.ok(adminUserService.listUsers(), request);
    }

    @GetMapping("/roles")
    @Operation(summary = "List available RBAC roles")
    public ApiResponse<List<RoleResponse>> listRoles(HttpServletRequest request) {
        return responseFactory.ok(adminUserService.listRoles(), request);
    }

    @PostMapping("/users")
    @Operation(summary = "Provision a new user account (admin-only)")
    public ResponseEntity<ApiResponse<UserProfileResponse>> createUser(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateUserRequest body,
            HttpServletRequest request
    ) {
        UUID actorId = UUID.fromString(jwt.getSubject());
        String actorEmail = jwt.getClaimAsString(SecurityConstants.CLAIM_EMAIL);
        UserProfileResponse created = adminUserService.createUser(
                actorId, actorEmail, body, request.getRemoteAddr(), request.getHeader("User-Agent"));
        return ResponseEntity.status(HttpStatus.CREATED).body(responseFactory.ok(created, request));
    }

    @PatchMapping("/users/{userId}/activate")
    @Operation(summary = "Activate a user account")
    public ApiResponse<UserProfileResponse> activateUser(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID userId,
            HttpServletRequest request
    ) {
        UUID actorId = UUID.fromString(jwt.getSubject());
        String actorEmail = jwt.getClaimAsString(SecurityConstants.CLAIM_EMAIL);
        return responseFactory.ok(
                adminUserService.activateUser(actorId, actorEmail, userId, request.getRemoteAddr(), request.getHeader("User-Agent")),
                request
        );
    }

    @PatchMapping("/users/{userId}/deactivate")
    @Operation(summary = "Deactivate a user account and revoke active sessions")
    public ApiResponse<UserProfileResponse> deactivateUser(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID userId,
            HttpServletRequest request
    ) {
        UUID actorId = UUID.fromString(jwt.getSubject());
        String actorEmail = jwt.getClaimAsString(SecurityConstants.CLAIM_EMAIL);
        return responseFactory.ok(
                adminUserService.deactivateUser(actorId, actorEmail, userId, request.getRemoteAddr(), request.getHeader("User-Agent")),
                request
        );
    }

    @PutMapping("/users/{userId}/roles")
    @Operation(summary = "Assign RBAC roles to a user and invalidate existing sessions")
    public ApiResponse<UserProfileResponse> updateRoles(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateUserRolesRequest body,
            HttpServletRequest request
    ) {
        UUID actorId = UUID.fromString(jwt.getSubject());
        String actorEmail = jwt.getClaimAsString(SecurityConstants.CLAIM_EMAIL);
        return responseFactory.ok(
                adminUserService.updateRoles(actorId, actorEmail, userId, body, request.getRemoteAddr(), request.getHeader("User-Agent")),
                request
        );
    }

    @GetMapping("/audit-events")
    @Operation(summary = "Query recent security audit events")
    public ApiResponse<List<SecurityAuditEventResponse>> listAuditEvents(
            @RequestParam(defaultValue = "50") int limit,
            HttpServletRequest request
    ) {
        return responseFactory.ok(adminUserService.listAuditEvents(limit), request);
    }
}
