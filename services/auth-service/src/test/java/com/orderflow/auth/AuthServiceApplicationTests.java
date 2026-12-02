package com.orderflow.auth;

import com.orderflow.auth.domain.Role;
import com.orderflow.auth.domain.User;
import com.orderflow.auth.service.JwtIssuanceService;
import com.orderflow.common.contract.CorrelationConstants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthServiceApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtIssuanceService jwtIssuanceService;

    @Test
    void healthEndpointReportsMinimalUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void jwksEndpointPublishesRsaPublicKey() throws Exception {
        mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"))
                .andExpect(jsonPath("$.keys[0].use").value("sig"));
    }

    @Test
    void systemEndpointsRequireValidJwtAndStripUntrustedIdentityHeaders() throws Exception {
        mockMvc.perform(get("/api/v1/system/info"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        String viewerJwt = issueSyntheticJwt("VIEWER");
        mockMvc.perform(get("/api/v1/system/info")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
                        .header(CorrelationConstants.CORRELATION_ID_HEADER, "auth-test-001"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationConstants.CORRELATION_ID_HEADER, "auth-test-001"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.serviceName").value("auth-service"))
                .andExpect(jsonPath("$.data.port").value(8081));

        mockMvc.perform(get("/api/v1/system/security-context")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
                        .header("X-User-Roles", "ADMIN")
                        .header("X-User-Id", "spoofed-id")
                        .header("X-User-Email", "attacker@evil.local"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authenticated").value(true))
                .andExpect(jsonPath("$.data.authorities[0]").value("ROLE_VIEWER"))
                .andExpect(jsonPath("$.data.spoofedHeaderPresent").value(false));
    }

    @Test
    void actuatorInfoRequiresAdminRole() throws Exception {
        String viewerJwt = issueSyntheticJwt("VIEWER");
        mockMvc.perform(get("/actuator/info")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        String adminJwt = issueSyntheticJwt("ADMIN");
        mockMvc.perform(get("/actuator/info")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk());
    }

    @Test
    void unauthenticatedBusinessPathIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/auth/admin/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    private String issueSyntheticJwt(String roleName) {
        User syntheticUser = new User(roleName.toLowerCase() + "@orderflow.local", "unused", "Synthetic User", true);
        ReflectionTestUtils.setField(syntheticUser, "id", UUID.randomUUID());
        syntheticUser.replaceRoles(Set.of(new Role(UUID.randomUUID(), roleName, "Test Role")));
        return jwtIssuanceService.issueAccessToken(syntheticUser, UUID.randomUUID(), Instant.now());
    }
}
