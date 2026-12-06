package com.orderflow.auth.dto;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AuthDtosRedactionTest {
    @Test
    void authenticationRecordDescriptionsOmitCredentialsAndIdentityFields() {
        String sample = "sensitive fixture value";
        var token = new AuthDtos.TokenSessionResponse("Bearer", sample, 300, null);
        List<Object> records = List.of(
                new AuthDtos.LoginRequest(sample, sample),
                new AuthDtos.ChangePasswordRequest(sample, sample),
                new AuthDtos.CreateUserRequest(sample, sample, sample, List.of()),
                token,
                new AuthDtos.AuthIssuedResult(token, sample, sample),
                new AuthDtos.ServiceTokenRequest(sample, sample),
                new AuthDtos.ServiceTokenResponse("Bearer", sample, 300, List.of())
        );
        for (Object record : records) {
            assertThat(record.toString()).contains("REDACTED").doesNotContain(sample);
        }
    }
}
