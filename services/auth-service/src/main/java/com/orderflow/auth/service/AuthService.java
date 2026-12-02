package com.orderflow.auth.service;

import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.auth.domain.RefreshToken;
import com.orderflow.auth.domain.Role;
import com.orderflow.auth.domain.User;
import com.orderflow.auth.dto.AuthDtos.AuthIssuedResult;
import com.orderflow.auth.dto.AuthDtos.ChangePasswordRequest;
import com.orderflow.auth.dto.AuthDtos.LoginRequest;
import com.orderflow.auth.dto.AuthDtos.TokenSessionResponse;
import com.orderflow.auth.dto.AuthDtos.UserProfileResponse;
import com.orderflow.auth.repository.RefreshTokenRepository;
import com.orderflow.auth.repository.UserRepository;
import com.orderflow.auth.security.PasswordPolicyValidator;
import com.orderflow.auth.security.TokenHashUtils;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.SecurityConstants;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Core authentication, refresh-token rotation, reuse detection, logout, and password management service.
 */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final JwtIssuanceService jwtIssuanceService;
    private final RedisRevocationService redisRevocationService;
    private final LoginRateLimiter loginRateLimiter;
    private final SecurityAuditService securityAuditService;
    private final AuthSecurityProperties authProperties;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            PasswordPolicyValidator passwordPolicyValidator,
            JwtIssuanceService jwtIssuanceService,
            RedisRevocationService redisRevocationService,
            LoginRateLimiter loginRateLimiter,
            SecurityAuditService securityAuditService,
            AuthSecurityProperties authProperties
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicyValidator = passwordPolicyValidator;
        this.jwtIssuanceService = jwtIssuanceService;
        this.redisRevocationService = redisRevocationService;
        this.loginRateLimiter = loginRateLimiter;
        this.securityAuditService = securityAuditService;
        this.authProperties = authProperties;
    }

    @Transactional
    public AuthIssuedResult login(LoginRequest request, String clientIp, String userAgent) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);

        try {
            loginRateLimiter.checkAllowed(clientIp, normalizedEmail);
        } catch (BusinessException ex) {
            if (ex.getErrorCode() == ErrorCode.RATE_LIMIT_EXCEEDED) {
                securityAuditService.record(
                        "RATE_LIMIT_EXCEEDED",
                        null,
                        normalizedEmail,
                        null,
                        normalizedEmail,
                        "BLOCKED",
                        "Login rate limit exceeded",
                        clientIp,
                        userAgent
                );
            }
            throw ex;
        }

        User user = userRepository.findByEmailIgnoreCase(normalizedEmail).orElse(null);
        if (user == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            loginRateLimiter.recordFailure(clientIp, normalizedEmail);
            securityAuditService.record(
                    "LOGIN_FAILURE",
                    user != null ? user.getId() : null,
                    normalizedEmail,
                    user != null ? user.getId() : null,
                    normalizedEmail,
                    "FAILURE",
                    "Invalid email or password",
                    clientIp,
                    userAgent
            );
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Invalid email or password");
        }

        if (!user.isActive()) {
            loginRateLimiter.recordFailure(clientIp, normalizedEmail);
            securityAuditService.record(
                    "LOGIN_FAILURE",
                    user.getId(),
                    user.getEmail(),
                    user.getId(),
                    user.getEmail(),
                    "DENIED",
                    "Disabled user account",
                    clientIp,
                    userAgent
            );
            throw new BusinessException(ErrorCode.FORBIDDEN, "User account is deactivated");
        }

        loginRateLimiter.clearFailures(clientIp, normalizedEmail);
        Instant now = Instant.now();
        user.setLastLoginAt(now);
        userRepository.save(user);

        UUID familyId = UUID.randomUUID();
        String rawRefreshToken = TokenHashUtils.generateOpaqueToken();
        RefreshToken refreshEntity = new RefreshToken(
                user,
                familyId,
                TokenHashUtils.sha256Hex(rawRefreshToken),
                null,
                now,
                now.plusSeconds(authProperties.getRefreshTokenTtlSeconds()),
                clientIp,
                userAgent
        );
        refreshTokenRepository.save(refreshEntity);

        String accessToken = jwtIssuanceService.issueAccessToken(user, familyId, now);
        String csrfToken = TokenHashUtils.generateCsrfToken();

        securityAuditService.record(
                "LOGIN_SUCCESS",
                user.getId(),
                user.getEmail(),
                user.getId(),
                user.getEmail(),
                "SUCCESS",
                "Authenticated session issued",
                clientIp,
                userAgent
        );

        return new AuthIssuedResult(
                new TokenSessionResponse(
                        "Bearer",
                        accessToken,
                        authProperties.getAccessTokenTtlSeconds(),
                        toProfile(user)
                ),
                rawRefreshToken,
                csrfToken
        );
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public AuthIssuedResult refresh(String rawRefreshToken, String clientIp, String userAgent) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Missing refresh token");
        }
        String tokenHash = TokenHashUtils.sha256Hex(rawRefreshToken);
        RefreshToken existing = refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "Invalid refresh token"));

        User user = existing.getUser();
        Instant now = Instant.now();

        if (existing.getUsedAt() != null) {
            refreshTokenRepository.revokeFamily(existing.getFamilyId(), now, "TOKEN_REUSE_DETECTED");
            redisRevocationService.revokeSessionFamily(existing.getFamilyId());
            securityAuditService.record(
                    "TOKEN_REUSE_DETECTED",
                    user.getId(),
                    user.getEmail(),
                    user.getId(),
                    user.getEmail(),
                    "BLOCKED",
                    "Attempted reuse of rotated or revoked refresh token; session family revoked",
                    clientIp,
                    userAgent
            );
            throw new BusinessException(
                    ErrorCode.UNAUTHORIZED,
                    "Refresh token reuse detected; session family revoked"
            );
        }

        if (existing.getRevokedAt() != null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Refresh token has been revoked");
        }

        if (existing.getExpiresAt().isBefore(now)) {
            existing.revoke(now, "EXPIRED");
            refreshTokenRepository.save(existing);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Refresh token has expired");
        }

        if (!user.isActive() || existing.getIssuedAt().isBefore(user.getTokenValidAfter())) {
            refreshTokenRepository.revokeFamily(existing.getFamilyId(), now, "USER_SESSION_INVALIDATED");
            redisRevocationService.revokeSessionFamily(existing.getFamilyId());
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "User session is no longer valid");
        }

        String nextRawRefreshToken = TokenHashUtils.generateOpaqueToken();
        RefreshToken rotated = new RefreshToken(
                user,
                existing.getFamilyId(),
                TokenHashUtils.sha256Hex(nextRawRefreshToken),
                existing.getId(),
                now,
                now.plusSeconds(authProperties.getRefreshTokenTtlSeconds()),
                clientIp,
                userAgent
        );
        existing.markUsed(rotated.getId(), now);
        refreshTokenRepository.save(rotated);
        refreshTokenRepository.save(existing);

        String accessToken = jwtIssuanceService.issueAccessToken(user, existing.getFamilyId(), now);
        String csrfToken = TokenHashUtils.generateCsrfToken();

        return new AuthIssuedResult(
                new TokenSessionResponse(
                        "Bearer",
                        accessToken,
                        authProperties.getAccessTokenTtlSeconds(),
                        toProfile(user)
                ),
                nextRawRefreshToken,
                csrfToken
        );
    }

    @Transactional
    public void logout(String rawRefreshToken, Jwt jwt, String clientIp, String userAgent) {
        Instant now = Instant.now();
        UUID userId = null;
        String email = null;

        if (jwt != null) {
            userId = parseUuid(jwt.getSubject());
            email = jwt.getClaimAsString(SecurityConstants.CLAIM_EMAIL);
            redisRevocationService.revokeAccessToken(jwt.getId(), jwt.getExpiresAt());
            UUID sid = parseUuid(jwt.getClaimAsString(SecurityConstants.CLAIM_SESSION_ID));
            if (sid != null) {
                refreshTokenRepository.revokeFamily(sid, now, "USER_LOGOUT");
                redisRevocationService.revokeSessionFamily(sid);
            }
        }

        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            String tokenHash = TokenHashUtils.sha256Hex(rawRefreshToken);
            refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(rt -> {
                refreshTokenRepository.revokeFamily(rt.getFamilyId(), now, "USER_LOGOUT");
                redisRevocationService.revokeSessionFamily(rt.getFamilyId());
            });
        }

        securityAuditService.record(
                "LOGOUT",
                userId,
                email,
                userId,
                email,
                "SUCCESS",
                "Session logged out",
                clientIp,
                userAgent
        );
    }

    @Transactional
    public void logoutAll(UUID userId, Jwt jwt, String clientIp, String userAgent) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "User not found"));
        Instant now = Instant.now();

        user.setTokenValidAfter(now.plusMillis(1));
        userRepository.save(user);
        refreshTokenRepository.revokeAllActiveForUser(user.getId(), now, "LOGOUT_ALL");
        redisRevocationService.revokeUserTokensBefore(user.getId(), now.plusMillis(1));
        if (jwt != null) {
            redisRevocationService.revokeAccessToken(jwt.getId(), jwt.getExpiresAt());
        }

        securityAuditService.record(
                "LOGOUT_ALL",
                user.getId(),
                user.getEmail(),
                user.getId(),
                user.getEmail(),
                "SUCCESS",
                "All active sessions invalidated",
                clientIp,
                userAgent
        );
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUser(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "User not found"));
        if (!user.isActive()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "User account is deactivated");
        }
        return toProfile(user);
    }

    @Transactional
    public void changePassword(
            UUID userId,
            ChangePasswordRequest request,
            Jwt jwt,
            String clientIp,
            String userAgent
    ) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "User not found"));
        if (!user.isActive()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "User account is deactivated");
        }
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            securityAuditService.record(
                    "PASSWORD_CHANGE_FAILURE",
                    user.getId(),
                    user.getEmail(),
                    user.getId(),
                    user.getEmail(),
                    "FAILURE",
                    "Current password verification failed",
                    clientIp,
                    userAgent
            );
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Current password is incorrect");
        }
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "New password must differ from current password");
        }

        passwordPolicyValidator.validate(request.newPassword());

        Instant now = Instant.now();
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setTokenValidAfter(now.plusMillis(1));
        userRepository.save(user);

        refreshTokenRepository.revokeAllActiveForUser(user.getId(), now, "PASSWORD_CHANGED");
        redisRevocationService.revokeUserTokensBefore(user.getId(), now.plusMillis(1));
        if (jwt != null) {
            redisRevocationService.revokeAccessToken(jwt.getId(), jwt.getExpiresAt());
        }

        securityAuditService.record(
                "PASSWORD_CHANGED",
                user.getId(),
                user.getEmail(),
                user.getId(),
                user.getEmail(),
                "SUCCESS",
                "Password rotated and active sessions invalidated",
                clientIp,
                userAgent
        );
    }

    public static UserProfileResponse toProfile(User user) {
        List<String> roleNames = user.getRoles().stream()
                .map(Role::getName)
                .sorted()
                .toList();
        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.isActive(),
                roleNames,
                user.getLastLoginAt(),
                user.getPasswordChangedAt(),
                user.getCreatedAt()
        );
    }

    private UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
