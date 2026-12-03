package com.orderflow.payment.controller;

import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.payment.dto.PaymentDtos.ActorContext;
import org.springframework.security.oauth2.jwt.Jwt;

final class PaymentSecurityActorExtractor {

    private PaymentSecurityActorExtractor() {
    }

    static ActorContext fromJwt(Jwt jwt) {
        if (jwt == null) {
            return new ActorContext("SYSTEM", "system@orderflow.local");
        }
        String userId = jwt.getSubject() != null ? jwt.getSubject() : "UNKNOWN";
        String email = jwt.getClaimAsString(SecurityConstants.CLAIM_EMAIL);
        if (email == null || email.isBlank()) {
            email = userId;
        }
        return new ActorContext(userId, email);
    }
}
