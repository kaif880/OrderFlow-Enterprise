package com.orderflow.common.web;

import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.CorrelationConstants;
import com.orderflow.common.contract.ErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = OrderFlowWebAutoConfigurationTest.TestApp.class)
@AutoConfigureMockMvc(addFilters = true)
@TestPropertySource(properties = {
        "server.port=8099",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration,org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration",
        "orderflow.service.id=test-service",
        "orderflow.service.display-name=Test Service",
        "orderflow.service.infrastructure-mode=STANDALONE",
        "orderflow.security.jwt.allow-ephemeral-test-key=true",
        "orderflow.security.jwt.revocation.enabled=false"
})
class OrderFlowWebAutoConfigurationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void systemInfoReturnsStandardEnvelopeAndPropagatesCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/system/info")
                        .header(CorrelationConstants.CORRELATION_ID_HEADER, "req-corr-001"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationConstants.CORRELATION_ID_HEADER, "req-corr-001"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.serviceName").value("test-service"))
                .andExpect(jsonPath("$.meta.correlationId").value("req-corr-001"));
    }

    @Test
    void businessExceptionUsesCanonicalErrorEnvelope() throws Exception {
        mockMvc.perform(get("/test/business-error"))
                .andExpect(status().isNotImplemented())
                .andExpect(header().exists(CorrelationConstants.CORRELATION_ID_HEADER))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("NOT_IMPLEMENTED"));
    }

    @Test
    void validationErrorReturnsFieldDetails() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("name"));
    }

    @Test
    void unexpectedExceptionDoesNotLeakStackTraceOrInternalMessage() throws Exception {
        mockMvc.perform(get("/test/unexpected-error"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.error.message").value("An unexpected internal error occurred"));
    }

    @Test
    void protectedEndpointReturnsUnauthorizedEnvelope() throws Exception {
        mockMvc.perform(get("/api/v1/protected-probe"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @SpringBootApplication
    @Import(TestProbeController.class)
    static class TestApp {
        @Bean
        SecurityFilterChain testSecurityFilterChain(
                HttpSecurity http,
                JsonSecurityErrorHandler errorHandler
        ) throws Exception {
            return http
                    .csrf(AbstractHttpConfigurer::disable)
                    .exceptionHandling(e -> e.authenticationEntryPoint(errorHandler))
                    .authorizeHttpRequests(auth -> auth
                            .requestMatchers("/api/v1/system/**", "/test/**").permitAll()
                            .anyRequest().authenticated())
                    .build();
        }
    }

    @RestController
    @RequestMapping("/test")
    static class TestProbeController {
        @GetMapping("/business-error")
        public void throwBusiness() {
            throw new BusinessException(ErrorCode.NOT_IMPLEMENTED, "Scheduled for Phase 2");
        }

        @PostMapping("/validate")
        public String validate(@Valid @RequestBody SamplePayload payload) {
            return payload.name();
        }

        @GetMapping("/unexpected-error")
        public void throwUnexpected() {
            throw new IllegalStateException("Sensitive internal state");
        }
    }

    record SamplePayload(@NotBlank String name) {
    }
}
