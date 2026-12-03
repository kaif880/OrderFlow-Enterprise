package com.orderflow.inventory.controller;

import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.inventory.dto.InventoryDtos.ActorContext;
import org.springframework.security.oauth2.jwt.Jwt;

final class SecurityActorExtractor {

    private SecurityActorExtractor() {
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
