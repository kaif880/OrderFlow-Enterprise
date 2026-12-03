package com.orderflow.order.controller;

import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.order.dto.OrderDtos.ActorContext;
import org.springframework.security.oauth2.jwt.Jwt;

final class OrderSecurityActorExtractor {

    private OrderSecurityActorExtractor() {
    }

    static ActorContext fromJwt(Jwt jwt) {
        if (jwt == null) {
            return new ActorContext("SYSTEM", "system@orderflow.local");
        }
        String subject = jwt.getSubject();
        String email = jwt.getClaimAsString(SecurityConstants.CLAIM_EMAIL);
        return new ActorContext(subject, email != null ? email : subject);
    }
}
