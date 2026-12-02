package com.orderflow.auth.service;

import com.orderflow.auth.domain.Role;
import com.orderflow.auth.domain.User;
import com.orderflow.auth.dto.AuthDtos.CreateUserRequest;
import com.orderflow.auth.dto.AuthDtos.RoleResponse;
import com.orderflow.auth.dto.AuthDtos.SecurityAuditEventResponse;
import com.orderflow.auth.dto.AuthDtos.UpdateUserRolesRequest;
import com.orderflow.auth.dto.AuthDtos.UserProfileResponse;
import com.orderflow.auth.repository.RefreshTokenRepository;
import com.orderflow.auth.repository.RoleRepository;
import com.orderflow.auth.repository.UserRepository;
import com.orderflow.auth.security.PasswordPolicyValidator;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.SecurityRole;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Administrator-only user provisioning, activation/deactivation, RBAC role updates, and audit queries.
 */
@Service
public class AdminUserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final RedisRevocationService redisRevocationService;
    private final SecurityAuditService securityAuditService;

    public AdminUserService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            PasswordPolicyValidator passwordPolicyValidator,
            RedisRevocationService redisRevocationService,
            SecurityAuditService securityAuditService
    ) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicyValidator = passwordPolicyValidator;
        this.redisRevocationService = redisRevocationService;
        this.securityAuditService = securityAuditService;
    }

    @Transactional(readOnly = true)
    public List<UserProfileResponse> listUsers() {
        return userRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(AuthService::toProfile)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<RoleResponse> listRoles() {
        return roleRepository.findAll().stream()
                .map(r -> new RoleResponse(r.getId(), r.getName(), r.getDescription()))
                .sorted((a, b) -> a.name().compareTo(b.name()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SecurityAuditEventResponse> listAuditEvents(int limit) {
        return securityAuditService.findRecent(limit).stream()
                .map(e -> new SecurityAuditEventResponse(
                        e.getId(),
                        e.getEventType(),
                        e.getActorUserId(),
                        e.getActorEmail(),
                        e.getTargetUserId(),
                        e.getTargetEmail(),
                        e.getOutcome(),
                        e.getReason(),
                        e.getCorrelationId(),
                        e.getClientIp(),
                        e.getOccurredAt()
                ))
                .toList();
    }

    @Transactional
    public UserProfileResponse createUser(
            UUID actorUserId,
            String actorEmail,
            CreateUserRequest request,
            String clientIp,
            String userAgent
    ) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new BusinessException(ErrorCode.CONFLICT, "A user with this email already exists");
        }

        passwordPolicyValidator.validate(request.password());
        Set<Role> resolvedRoles = resolveRoles(request.roles());

        User user = new User(
                normalizedEmail,
                passwordEncoder.encode(request.password()),
                request.fullName().trim(),
                true
        );
        user.replaceRoles(resolvedRoles);
        User saved = userRepository.save(user);

        securityAuditService.record(
                "USER_CREATED",
                actorUserId,
                actorEmail,
                saved.getId(),
                saved.getEmail(),
                "SUCCESS",
                "User provisioned with roles " + resolvedRoles.stream().map(Role::getName).sorted().toList(),
                clientIp,
                userAgent
        );
        return AuthService.toProfile(saved);
    }

    @Transactional
    public UserProfileResponse activateUser(
            UUID actorUserId,
            String actorEmail,
            UUID targetUserId,
            String clientIp,
            String userAgent
    ) {
        User target = findUserOrThrow(targetUserId);
        target.setActive(true);
        User saved = userRepository.save(target);

        securityAuditService.record(
                "USER_ACTIVATED",
                actorUserId,
                actorEmail,
                saved.getId(),
                saved.getEmail(),
                "SUCCESS",
                "User account activated",
                clientIp,
                userAgent
        );
        return AuthService.toProfile(saved);
    }

    @Transactional
    public UserProfileResponse deactivateUser(
            UUID actorUserId,
            String actorEmail,
            UUID targetUserId,
            String clientIp,
            String userAgent
    ) {
        User target = findUserOrThrow(targetUserId);
        if (target.getId().equals(actorUserId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "Administrators cannot deactivate their own account");
        }
        boolean isTargetAdmin = target.getRoles().stream().anyMatch(r -> "ADMIN".equals(r.getName()));
        if (isTargetAdmin && userRepository.countAdminUsers() <= 1) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot deactivate the last administrator account");
        }

        Instant now = Instant.now();
        target.setActive(false);
        target.setTokenValidAfter(now.plusMillis(1));
        User saved = userRepository.save(target);

        refreshTokenRepository.revokeAllActiveForUser(saved.getId(), now, "USER_DEACTIVATED");
        redisRevocationService.revokeUserTokensBefore(saved.getId(), now.plusMillis(1));

        securityAuditService.record(
                "USER_DEACTIVATED",
                actorUserId,
                actorEmail,
                saved.getId(),
                saved.getEmail(),
                "SUCCESS",
                "User account deactivated and active sessions revoked",
                clientIp,
                userAgent
        );
        return AuthService.toProfile(saved);
    }

    @Transactional
    public UserProfileResponse updateRoles(
            UUID actorUserId,
            String actorEmail,
            UUID targetUserId,
            UpdateUserRolesRequest request,
            String clientIp,
            String userAgent
    ) {
        User target = findUserOrThrow(targetUserId);
        Set<Role> resolvedRoles = resolveRoles(request.roles());

        boolean wasAdmin = target.getRoles().stream().anyMatch(r -> "ADMIN".equals(r.getName()));
        boolean remainsAdmin = resolvedRoles.stream().anyMatch(r -> "ADMIN".equals(r.getName()));
        if (wasAdmin && !remainsAdmin && userRepository.countAdminUsers() <= 1) {
            throw new BusinessException(ErrorCode.CONFLICT, "Cannot remove ADMIN role from the last administrator");
        }

        Instant now = Instant.now();
        target.replaceRoles(resolvedRoles);
        target.setTokenValidAfter(now.plusMillis(1));
        User saved = userRepository.save(target);

        refreshTokenRepository.revokeAllActiveForUser(saved.getId(), now, "USER_ROLES_UPDATED");
        redisRevocationService.revokeUserTokensBefore(saved.getId(), now.plusMillis(1));

        securityAuditService.record(
                "USER_ROLES_UPDATED",
                actorUserId,
                actorEmail,
                saved.getId(),
                saved.getEmail(),
                "SUCCESS",
                "Updated roles to " + resolvedRoles.stream().map(Role::getName).sorted().toList(),
                clientIp,
                userAgent
        );
        return AuthService.toProfile(saved);
    }

    private User findUserOrThrow(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "User not found"));
    }

    private Set<Role> resolveRoles(List<String> requestedRoles) {
        List<String> normalized = requestedRoles.stream()
                .map(r -> SecurityRole.fromString(r)
                        .map(Enum::name)
                        .orElseThrow(() -> new BusinessException(
                                ErrorCode.VALIDATION_ERROR, "Unknown RBAC role: " + r)))
                .distinct()
                .toList();

        List<Role> found = roleRepository.findByNameIn(normalized);
        if (found.size() != normalized.size()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "One or more requested roles are not seeded");
        }
        return new HashSet<>(found);
    }
}
