package com.orderflow.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderflow.auth.domain.RefreshToken;
import com.orderflow.auth.domain.Role;
import com.orderflow.auth.domain.SecurityAuditEvent;
import com.orderflow.auth.domain.User;
import com.orderflow.auth.repository.RefreshTokenRepository;
import com.orderflow.auth.repository.RoleRepository;
import com.orderflow.auth.repository.SecurityAuditEventRepository;
import com.orderflow.auth.repository.UserRepository;
import com.orderflow.auth.security.TokenHashUtils;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.contract.SecurityRole;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "logging.level.org.springframework.web=DEBUG")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class AuthFlowIntegrationTest {

    private static final String ADMIN_EMAIL = "admin.test@orderflow.local";
    private static final String ADMIN_PASSWORD = "Admin#Password2026!";

    @DynamicPropertySource
    static void serviceClientProps(DynamicPropertyRegistry registry) {
        registry.add("orderflow.auth.service-client.client-id", () -> "order-service");
        registry.add("orderflow.auth.service-client.client-secret", () -> "test-service-secret-2026");
        registry.add("orderflow.auth.payment-service-client.client-id", () -> "payment-service");
        registry.add("orderflow.auth.payment-service-client.client-secret", () -> "test-payment-service-secret-2026");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private SecurityAuditEventRepository auditEventRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        auditEventRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
        if (roleRepository.count() == 0) {
            for (SecurityRole role : SecurityRole.values()) {
                roleRepository.save(new Role(UUID.randomUUID(), role.name(), role.getDescription()));
            }
        }
        Role adminRole = roleRepository.findByNameIgnoreCase("ADMIN").orElseThrow();
        User admin = new User(ADMIN_EMAIL, passwordEncoder.encode(ADMIN_PASSWORD), "Admin Tester", true);
        admin.replaceRoles(Set.of(adminRole));
        userRepository.save(admin);
    }

    @Test
    void transportAndDebugLogsDoNotEchoCredentials(CapturedOutput output) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new com.orderflow.auth.dto.AuthDtos.LoginRequest(ADMIN_EMAIL, ADMIN_PASSWORD))))
                .andExpect(status().isOk()).andReturn();
        String access = readDataField(login, "accessToken");
        String refresh = login.getResponse().getCookie(SecurityConstants.REFRESH_COOKIE_NAME).getValue();
        String invalid = "short-value";
        MvcResult rejected = mockMvc.perform(post("/api/v1/auth/change-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new com.orderflow.auth.dto.AuthDtos.ChangePasswordRequest(ADMIN_PASSWORD, invalid))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("newPassword"))
                .andExpect(jsonPath("$.error.fieldErrors[0].rejectedValue").doesNotExist())
                .andReturn();
        assertThat(rejected.getResponse().getContentAsString()).doesNotContain(ADMIN_PASSWORD, invalid, access, refresh);
        assertThat(output.getAll()).contains("LoginRequest[REDACTED]").doesNotContain(ADMIN_PASSWORD, invalid, access, refresh);
    }

    @Test
    void fullLoginRefreshReuseDetectionPasswordChangeAndLogoutLifecycleWorks() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.user.email").value(ADMIN_EMAIL))
                .andReturn();

        User storedAdmin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        assertThat(storedAdmin.getPasswordHash()).startsWith("$2");
        assertThat(storedAdmin.getPasswordHash()).doesNotContain(ADMIN_PASSWORD);

        String accessToken1 = readDataField(loginResult, "accessToken");
        Cookie refreshCookie1 = loginResult.getResponse().getCookie(SecurityConstants.REFRESH_COOKIE_NAME);
        Cookie csrfCookie1 = loginResult.getResponse().getCookie(SecurityConstants.CSRF_COOKIE_NAME);
        assertThat(refreshCookie1).isNotNull();
        assertThat(refreshCookie1.isHttpOnly()).isTrue();
        assertThat(csrfCookie1).isNotNull();

        RefreshToken storedRt1 = refreshTokenRepository.findByTokenHash(TokenHashUtils.sha256Hex(refreshCookie1.getValue()))
                .orElseThrow();
        assertThat(storedRt1.getTokenHash()).hasSize(64);
        assertThat(storedRt1.getTokenHash()).isNotEqualTo(refreshCookie1.getValue());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(ADMIN_EMAIL));

        // Missing CSRF header on refresh must fail with 403
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie1, csrfCookie1))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        // Valid rotation succeeds and yields a brand new cookie pair
        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie1, csrfCookie1)
                        .header(SecurityConstants.CSRF_HEADER_NAME, csrfCookie1.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andReturn();

        Cookie refreshCookie2 = refreshResult.getResponse().getCookie(SecurityConstants.REFRESH_COOKIE_NAME);
        Cookie csrfCookie2 = refreshResult.getResponse().getCookie(SecurityConstants.CSRF_COOKIE_NAME);
        assertThat(refreshCookie2).isNotNull();
        assertThat(refreshCookie2.getValue()).isNotEqualTo(refreshCookie1.getValue());

        // Replaying old refresh token triggers reuse detection & revokes the whole family
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie1, csrfCookie1)
                        .header(SecurityConstants.CSRF_HEADER_NAME, csrfCookie1.getValue()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        List<RefreshToken> familyTokens = refreshTokenRepository.findAll().stream()
                .filter(rt -> rt.getFamilyId().equals(storedRt1.getFamilyId()))
                .toList();
        assertThat(familyTokens).hasSize(2);
        assertThat(familyTokens).allSatisfy(rt -> assertThat(rt.getRevokedAt()).isNotNull());

        // Even the newer rotated token from the compromised family is now rejected
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie2, csrfCookie2)
                        .header(SecurityConstants.CSRF_HEADER_NAME, csrfCookie2.getValue()))
                .andExpect(status().isUnauthorized());

        // Login again, test change-password invalidation & new password login
        MvcResult loginAgain = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String accessToken2 = readDataField(loginAgain, "accessToken");

        // Reject weak password policy
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + ADMIN_PASSWORD + "\",\"newPassword\":\"weak\"}"))
                .andExpect(status().isBadRequest());

        // Reject wrong current password
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"WrongPass#999!\",\"newPassword\":\"Rotated#Pass2026!\"}"))
                .andExpect(status().isUnauthorized());

        String rotatedPassword = "Rotated#Pass2026!";
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + ADMIN_PASSWORD + "\",\"newPassword\":\"" + rotatedPassword + "\"}"))
                .andExpect(status().isOk());

        // Old password fails, new password succeeds, and audit logs never contain secrets
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());

        MvcResult rotatedLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + rotatedPassword + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String accessToken3 = readDataField(rotatedLogin, "accessToken");
        Cookie refreshCookie3 = rotatedLogin.getResponse().getCookie(SecurityConstants.REFRESH_COOKIE_NAME);
        Cookie csrfCookie3 = rotatedLogin.getResponse().getCookie(SecurityConstants.CSRF_COOKIE_NAME);

        // Logout & logout-all succeed
        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken3)
                        .cookie(refreshCookie3, csrfCookie3)
                        .header(SecurityConstants.CSRF_HEADER_NAME, csrfCookie3.getValue()))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/auth/logout-all")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken3))
                .andExpect(status().isOk());

        List<SecurityAuditEvent> events = auditEventRepository.findAll();
        assertThat(events).extracting(SecurityAuditEvent::getEventType)
                .contains("LOGIN_SUCCESS", "TOKEN_REUSE_DETECTED", "PASSWORD_CHANGED", "LOGIN_FAILURE", "LOGOUT", "LOGOUT_ALL");
        assertThat(events).allSatisfy(event -> {
            if (event.getReason() != null) {
                assertThat(event.getReason()).doesNotContain(ADMIN_PASSWORD);
                assertThat(event.getReason()).doesNotContain(rotatedPassword);
                assertThat(event.getReason()).doesNotContain(refreshCookie1.getValue());
            }
        });
    }

    @Test
    void adminUserManagementRbacDeactivationAndPublicRegistrationLockdown() throws Exception {
        // Public registration endpoint does not exist / is blocked
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"rogue@orderflow.local\",\"password\":\"RoguePass#2026!\"}"))
                .andExpect(status().isUnauthorized());

        MvcResult adminLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String adminToken = readDataField(adminLogin, "accessToken");

        // Admin creates a VIEWER user
        String viewerPassword = "Viewer#Strong2026!";
        MvcResult createdUser = mockMvc.perform(post("/api/v1/auth/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "viewer.ops@orderflow.local",
                                  "fullName": "Viewer Ops",
                                  "password": "Viewer#Strong2026!",
                                  "roles": ["VIEWER"]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.email").value("viewer.ops@orderflow.local"))
                .andExpect(jsonPath("$.data.roles[0]").value("VIEWER"))
                .andReturn();

        UUID viewerId = UUID.fromString(readDataField(createdUser, "id"));

        // Viewer logs in and tries admin endpoint -> 403 + AUTHZ_DENIED audit event
        MvcResult viewerLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"viewer.ops@orderflow.local\",\"password\":\"" + viewerPassword + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String viewerToken = readDataField(viewerLogin, "accessToken");
        Cookie viewerRefresh = viewerLogin.getResponse().getCookie(SecurityConstants.REFRESH_COOKIE_NAME);
        Cookie viewerCsrf = viewerLogin.getResponse().getCookie(SecurityConstants.CSRF_COOKIE_NAME);

        mockMvc.perform(get("/api/v1/auth/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/v1/auth/admin/audit-events")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerToken))
                .andExpect(status().isForbidden());

        // Admin updates roles -> existing refresh tokens invalidated
        mockMvc.perform(put("/api/v1/auth/admin/users/" + viewerId + "/roles")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"OPERATIONS_MANAGER\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles[0]").value("OPERATIONS_MANAGER"));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(viewerRefresh, viewerCsrf)
                        .header(SecurityConstants.CSRF_HEADER_NAME, viewerCsrf.getValue()))
                .andExpect(status().isUnauthorized());

        // Admin deactivates user -> login rejected with 403, reactivates -> login succeeds again
        mockMvc.perform(patch("/api/v1/auth/admin/users/" + viewerId + "/deactivate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"viewer.ops@orderflow.local\",\"password\":\"" + viewerPassword + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(patch("/api/v1/auth/admin/users/" + viewerId + "/activate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(true));

        // Admin inspects audit logs endpoint
        mockMvc.perform(get("/api/v1/auth/admin/audit-events?limit=25")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        assertThat(auditEventRepository.findAll()).extracting(SecurityAuditEvent::getEventType)
                .contains("USER_CREATED", "AUTHZ_DENIED", "USER_ROLES_UPDATED", "USER_DEACTIVATED", "USER_ACTIVATED");
    }

    @Test
    void loginRateLimiterBlocksExcessiveFailedAttemptsWith429() throws Exception {
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .header("X-Forwarded-For", "198.51.100.77")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"WrongPassword#99\"}"))
                    .andExpect(status().isUnauthorized());
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .header("X-Forwarded-For", "198.51.100.77")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"WrongPassword#99\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("RATE_LIMIT_EXCEEDED"));

        assertThat(auditEventRepository.findAll()).extracting(SecurityAuditEvent::getEventType)
                .contains("RATE_LIMIT_EXCEEDED");
    }

    @Test
    void serviceTokenEndpointRequiresValidClientCredentialsAndIssuesScopedJwt() throws Exception {
        mockMvc.perform(post("/api/v1/auth/internal/service-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"order-service\",\"clientSecret\":\"wrong-secret\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        MvcResult issued = mockMvc.perform(post("/api/v1/auth/internal/service-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"order-service\",\"clientSecret\":\"test-service-secret-2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.scopes[0]").value("INVENTORY_ORCHESTRATION"))
                .andReturn();

        String serviceJwt = readDataField(issued, "accessToken");
        assertThat(serviceJwt).isNotBlank();

        // Scoped service token cannot invoke admin user management endpoints (least privilege)
        mockMvc.perform(get("/api/v1/auth/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceJwt))
                .andExpect(status().isForbidden());

        // Payment service client receives PAYMENT_ORCHESTRATION scope only
        MvcResult paymentIssued = mockMvc.perform(post("/api/v1/auth/internal/service-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"payment-service\",\"clientSecret\":\"test-payment-service-secret-2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scopes[0]").value("PAYMENT_ORCHESTRATION"))
                .andReturn();

        assertThat(readDataField(paymentIssued, "accessToken")).isNotBlank();
    }

    private String readDataField(MvcResult result, String fieldName) throws Exception {
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path(fieldName).asText();
    }
}
