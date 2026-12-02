package com.orderflow.auth.service;

import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.auth.domain.Role;
import com.orderflow.auth.domain.User;
import com.orderflow.auth.security.RsaKeyProvider;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.common.web.security.OrderFlowJwtProperties;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Issues short-lived RS256 JWT access tokens containing user identity, role claims, and session family ID.
 */
@Service
public class JwtIssuanceService {

    private final RsaKeyProvider keyProvider;
    private final OrderFlowJwtProperties jwtProperties;
    private final AuthSecurityProperties authProperties;

    public JwtIssuanceService(
            RsaKeyProvider keyProvider,
            OrderFlowJwtProperties jwtProperties,
            AuthSecurityProperties authProperties
    ) {
        this.keyProvider = keyProvider;
        this.jwtProperties = jwtProperties;
        this.authProperties = authProperties;
    }

    public String issueAccessToken(User user, UUID familyId, Instant now) {
        List<String> roleNames = user.getRoles().stream()
                .map(Role::getName)
                .sorted()
                .toList();

        Instant expiresAt = now.plusSeconds(authProperties.getAccessTokenTtlSeconds());
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
                .keyId(authProperties.getKeyId())
                .build();

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString())
                .issuer(jwtProperties.getIssuer())
                .audience(List.of(jwtProperties.getAudience()))
                .subject(user.getId().toString())
                .issuedAt(now)
                .notBefore(now.minusSeconds(5))
                .expiresAt(expiresAt)
                .claim(SecurityConstants.CLAIM_EMAIL, user.getEmail())
                .claim(SecurityConstants.CLAIM_FULL_NAME, user.getFullName())
                .claim(SecurityConstants.CLAIM_ROLES, roleNames)
                .claim(SecurityConstants.CLAIM_SESSION_ID, familyId.toString())
                .build();

        return keyProvider.getJwtEncoder().encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
