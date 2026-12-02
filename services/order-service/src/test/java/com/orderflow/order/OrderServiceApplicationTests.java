package com.orderflow.order;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.SecurityConstants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrderServiceApplicationTests {

    private static final KeyPair RSA_KEY_PAIR = generateKeyPair();

    @DynamicPropertySource
    static void jwtProps(DynamicPropertyRegistry registry) {
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(RSA_KEY_PAIR.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        registry.add("orderflow.security.jwt.public-key-pem", () -> pem);
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthEndpointReportsMinimalUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void systemInfoRequiresJwtAndStripsSpoofedHeaders() throws Exception {
        mockMvc.perform(get("/api/v1/system/info"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        String viewerJwt = signToken("https://auth.orderflow.local", "orderflow-api", Instant.now().plusSeconds(300), List.of("VIEWER"));
        mockMvc.perform(get("/api/v1/system/info")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
                        .header(CorrelationConstants.CORRELATION_ID_HEADER, "order-test-001"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationConstants.CORRELATION_ID_HEADER, "order-test-001"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.serviceName").value("order-service"))
                .andExpect(jsonPath("$.data.port").value(8082));

        mockMvc.perform(get("/api/v1/system/security-context")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authorities[0]").value("ROLE_VIEWER"))
                .andExpect(jsonPath("$.data.spoofedHeaderPresent").value(false));
    }

    @Test
    void directAccessRejectsExpiredWrongAudienceAndWrongRoleTokens() throws Exception {
        String expired = signToken("https://auth.orderflow.local", "orderflow-api", Instant.now().minusSeconds(120), List.of("ADMIN"));
        mockMvc.perform(get("/api/v1/system/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized());

        String wrongAudience = signToken("https://auth.orderflow.local", "wrong-api", Instant.now().plusSeconds(300), List.of("ADMIN"));
        mockMvc.perform(get("/api/v1/system/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongAudience))
                .andExpect(status().isUnauthorized());

        String viewerJwt = signToken("https://auth.orderflow.local", "orderflow-api", Instant.now().plusSeconds(300), List.of("VIEWER"));
        mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
                .andExpect(status().isForbidden());

        String adminJwt = signToken("https://auth.orderflow.local", "orderflow-api", Instant.now().plusSeconds(300), List.of("ADMIN"));
        mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk());
    }

    @Test
    void unauthenticatedBusinessPathIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/orders")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String signToken(String iss, String aud, Instant exp, List<String> roles) throws Exception {
        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder()
                        .jwtID(UUID.randomUUID().toString())
                        .issuer(iss)
                        .audience(aud)
                        .subject(UUID.randomUUID().toString())
                        .issueTime(Date.from(Instant.now().minusSeconds(10)))
                        .expirationTime(Date.from(exp))
                        .claim(SecurityConstants.CLAIM_ROLES, roles)
                        .claim(SecurityConstants.CLAIM_SESSION_ID, UUID.randomUUID().toString())
                        .build()
        );
        signed.sign(new RSASSASigner((RSAPrivateKey) RSA_KEY_PAIR.getPrivate()));
        return signed.serialize();
    }
}
