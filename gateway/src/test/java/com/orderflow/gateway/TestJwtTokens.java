package com.orderflow.gateway;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderflow.common.contract.SecurityConstants;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

final class TestJwtTokens {

    static final KeyPair RSA_KEY_PAIR = generateKeyPair();
    static final String PUBLIC_KEY_PEM = toPublicKeyPem(RSA_KEY_PAIR);

    private TestJwtTokens() {
    }

    static String signRs256(
            String issuer,
            String audience,
            Instant expiresAt,
            List<String> roles,
            String jti,
            String sid
    ) {
        try {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .type(JOSEObjectType.JWT)
                    .keyID("test-key-1")
                    .build();

            Instant now = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .jwtID(jti != null ? jti : UUID.randomUUID().toString())
                    .issuer(issuer)
                    .audience(audience)
                    .subject("00000000-0000-4000-8000-000000000001")
                    .issueTime(Date.from(now.minusSeconds(10)))
                    .expirationTime(Date.from(expiresAt))
                    .claim(SecurityConstants.CLAIM_EMAIL, "test.user@orderflow.local")
                    .claim(SecurityConstants.CLAIM_FULL_NAME, "Test User")
                    .claim(SecurityConstants.CLAIM_ROLES, roles)
                    .claim(SecurityConstants.CLAIM_SESSION_ID, sid != null ? sid : UUID.randomUUID().toString())
                    .build();

            SignedJWT signed = new SignedJWT(header, claims);
            signed.sign(new RSASSASigner((RSAPrivateKey) RSA_KEY_PAIR.getPrivate()));
            return signed.serialize();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test RS256 JWT", ex);
        }
    }

    static String signHs256(String issuer, String audience) {
        try {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.HS256)
                    .type(JOSEObjectType.JWT)
                    .build();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .jwtID(UUID.randomUUID().toString())
                    .issuer(issuer)
                    .audience(audience)
                    .subject("00000000-0000-4000-8000-000000000001")
                    .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                    .claim(SecurityConstants.CLAIM_ROLES, List.of("ADMIN"))
                    .claim(SecurityConstants.CLAIM_SESSION_ID, UUID.randomUUID().toString())
                    .build();
            SignedJWT signed = new SignedJWT(header, claims);
            signed.sign(new MACSigner("test-hmac-secret-at-least-32-bytes-long".getBytes(StandardCharsets.UTF_8)));
            return signed.serialize();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test HS256 JWT", ex);
        }
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String toPublicKeyPem(KeyPair pair) {
        String base64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----";
    }
}
