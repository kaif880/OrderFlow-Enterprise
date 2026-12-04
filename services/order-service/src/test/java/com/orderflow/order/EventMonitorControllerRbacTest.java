package com.orderflow.order;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.messaging.OutboxEventEntity;
import com.orderflow.common.messaging.OutboxEventRepository;
import com.orderflow.common.messaging.OutboxStatus;
import com.orderflow.order.domain.SagaExecutionStatus;
import com.orderflow.order.domain.SagaInstance;
import com.orderflow.order.domain.SagaType;
import com.orderflow.order.repository.SagaInstanceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EventMonitorControllerRbacTest {

    private static final KeyPair KEY_PAIR = generateKeyPair();

    @DynamicPropertySource
    static void jwtProps(DynamicPropertyRegistry registry) {
        String publicPem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(KEY_PAIR.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        registry.add("orderflow.security.jwt.public-key-pem", () -> publicPem);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private SagaInstanceRepository sagaRepository;
    @Autowired private OutboxEventRepository outboxRepository;

    @Test
    void enforcesEventMonitorRbacAndBlocksUnrestrictedPublishedOutboxReplay() throws Exception {
        SagaInstance completedSaga = sagaRepository.saveAndFlush(SagaInstance.start(
                UUID.randomUUID(), "ORD-RBAC-1", SagaType.ORDER_FULFILLMENT, "corr-rbac-1",
                "ops-1", "ops@orderflow.local"
        ));
        completedSaga.advance("COMPLETED", "COMPLETED", SagaExecutionStatus.COMPLETED, null);
        sagaRepository.saveAndFlush(completedSaga);

        OutboxEventEntity publishedOutbox = outboxRepository.saveAndFlush(OutboxEventEntity.create(
                UUID.randomUUID(), "order.confirm.inventory.requested", 1,
                "orderflow.events.exchange", "order.command.inventory.confirm",
                completedSaga.getId(), "ORDER", completedSaga.getOrderId().toString(),
                "corr-rbac-1", null, "order-service", "{\"ok\":true}", 3
        ));
        publishedOutbox.markPublished();
        outboxRepository.saveAndFlush(publishedOutbox);

        String adminToken = signToken("admin-1", "admin@orderflow.local", List.of("ADMIN"));
        String opsToken = signToken("ops-1", "ops@orderflow.local", List.of("OPERATIONS_MANAGER"));
        String financeToken = signToken("fin-1", "fin@orderflow.local", List.of("FINANCE_MANAGER"));
        String viewerToken = signToken("view-1", "view@orderflow.local", List.of("VIEWER"));

        // Allowed roles -> 200 OK
        mockMvc.perform(get("/api/v1/events/summary").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(get("/api/v1/events/sagas").header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(get("/api/v1/events/sagas/" + completedSaga.getId()).header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.saga.status").value("COMPLETED"));

        // Restricted roles -> 403 Forbidden
        mockMvc.perform(get("/api/v1/events/summary").header(HttpHeaders.AUTHORIZATION, "Bearer " + financeToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/events/dlq").header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerToken))
                .andExpect(status().isForbidden());

        // Safe replay guard: published outbox replay returns 409 Conflict even for ADMIN
        mockMvc.perform(post("/api/v1/events/outbox/" + publishedOutbox.getId() + "/replay")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Attempt illegal replay\"}"))
                .andExpect(status().isConflict());
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String signToken(String userId, String email, List<String> roles) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .jwtID(UUID.randomUUID().toString())
                .subject(userId)
                .issuer("https://auth.orderflow.local")
                .audience("orderflow-api")
                .issueTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .claim(SecurityConstants.CLAIM_EMAIL, email)
                .claim(SecurityConstants.CLAIM_ROLES, roles)
                .claim(SecurityConstants.CLAIM_SESSION_ID, UUID.randomUUID().toString())
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                claims
        );
        jwt.sign(new RSASSASigner((RSAPrivateKey) KEY_PAIR.getPrivate()));
        return jwt.serialize();
    }
}
