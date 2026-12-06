package com.orderflow.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {
        @Override
        public String toString() {
            return "LoginRequest[REDACTED]";
        }
    }

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Size(min = 12, max = 128) String newPassword
    ) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[REDACTED]";
        }
    }

    public record CreateUserRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 2, max = 150) String fullName,
            @NotBlank @Size(min = 12, max = 128) String password,
            @NotEmpty List<String> roles
    ) {
        @Override
        public String toString() {
            return "CreateUserRequest[REDACTED]";
        }
    }

    public record UpdateUserRolesRequest(
            @NotEmpty List<String> roles
    ) {
    }

    public record UserProfileResponse(
            UUID id,
            String email,
            String fullName,
            boolean active,
            List<String> roles,
            Instant lastLoginAt,
            Instant passwordChangedAt,
            Instant createdAt
    ) {
    }

    public record TokenSessionResponse(
            String tokenType,
            String accessToken,
            long expiresInSeconds,
            UserProfileResponse user
    ) {
        @Override
        public String toString() {
            return "TokenSessionResponse[REDACTED]";
        }
    }

    public record RoleResponse(
            UUID id,
            String name,
            String description
    ) {
    }

    public record SecurityAuditEventResponse(
            UUID id,
            String eventType,
            UUID actorUserId,
            String actorEmail,
            UUID targetUserId,
            String targetEmail,
            String outcome,
            String reason,
            String correlationId,
            String clientIp,
            Instant occurredAt
    ) {
    }

    public record AuthIssuedResult(
            TokenSessionResponse response,
            String rawRefreshToken,
            String csrfToken
    ) {
        @Override
        public String toString() {
            return "AuthIssuedResult[REDACTED]";
        }
    }

    public record ServiceTokenRequest(
            @NotBlank String clientId,
            @NotBlank String clientSecret
    ) {
        @Override
        public String toString() {
            return "ServiceTokenRequest[REDACTED]";
        }
    }

    public record ServiceTokenResponse(
            String tokenType,
            String accessToken,
            long expiresInSeconds,
            List<String> scopes
    ) {
        @Override
        public String toString() {
            return "ServiceTokenResponse[REDACTED]";
        }
    }
}
