package com.orderflow.auth.service;

import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.auth.domain.Role;
import com.orderflow.auth.domain.User;
import com.orderflow.auth.repository.RoleRepository;
import com.orderflow.auth.repository.UserRepository;
import com.orderflow.auth.security.PasswordPolicyValidator;
import com.orderflow.common.contract.SecurityRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Set;

/**
 * Safely provisions the initial ADMIN user strictly from environment variables when no ADMIN exists.
 * Never falls back to hardcoded default credentials.
 */
@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final AuthSecurityProperties authProperties;
    private final SecurityAuditService securityAuditService;

    public AdminBootstrapRunner(
            UserRepository userRepository,
            RoleRepository roleRepository,
            PasswordEncoder passwordEncoder,
            PasswordPolicyValidator passwordPolicyValidator,
            AuthSecurityProperties authProperties,
            SecurityAuditService securityAuditService
    ) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicyValidator = passwordPolicyValidator;
        this.authProperties = authProperties;
        this.securityAuditService = securityAuditService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (userRepository.countAdminUsers() > 0) {
            return;
        }

        Role adminRole = roleRepository.findByNameIgnoreCase(SecurityRole.ADMIN.name()).orElse(null);
        if (adminRole == null) {
            return;
        }

        AuthSecurityProperties.BootstrapAdminProperties bootstrap = authProperties.getBootstrapAdmin();
        if (bootstrap.getEmail() == null || bootstrap.getEmail().isBlank()
                || bootstrap.getPassword() == null || bootstrap.getPassword().isBlank()) {
            log.warn("No ADMIN account exists and ORDERFLOW_BOOTSTRAP_ADMIN_EMAIL / ORDERFLOW_BOOTSTRAP_ADMIN_PASSWORD are unset; skipping first-admin bootstrap.");
            return;
        }

        String normalizedEmail = bootstrap.getEmail().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            return;
        }

        passwordPolicyValidator.validate(bootstrap.getPassword());

        User admin = new User(
                normalizedEmail,
                passwordEncoder.encode(bootstrap.getPassword()),
                bootstrap.getFullName() != null && !bootstrap.getFullName().isBlank()
                        ? bootstrap.getFullName().trim()
                        : "Platform Administrator",
                true
        );
        admin.replaceRoles(Set.of(adminRole));
        User saved = userRepository.save(admin);

        securityAuditService.record(
                "USER_CREATED",
                null,
                "system-bootstrap",
                saved.getId(),
                saved.getEmail(),
                "SUCCESS",
                "Initial ADMIN provisioned via environment bootstrap",
                "127.0.0.1",
                "AdminBootstrapRunner"
        );
        log.info("Initial ADMIN account provisioned via environment configuration [email={}]", saved.getEmail());
    }
}
