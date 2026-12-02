package com.orderflow.auth.security;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.common.contract.PemKeyUtils;
import com.orderflow.common.web.security.OrderFlowJwtProperties;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.List;
import java.util.Map;

/**
 * Loads or initializes the RS256 asymmetric keypair for JWT issuance and JWKS publication.
 */
@Component
public class RsaKeyProvider {

    private final RSAPublicKey publicKey;
    private final RSAPrivateKey privateKey;
    private final RSAKey rsaJwk;
    private final JWKSet publicJwkSet;
    private final JwtEncoder jwtEncoder;

    public RsaKeyProvider(AuthSecurityProperties authProps, OrderFlowJwtProperties jwtProps) {
        String privPem = PemKeyUtils.loadPemContent(authProps.getPrivateKeyPem(), authProps.getPrivateKeyPath());
        String pubPem = PemKeyUtils.loadPemContent(jwtProps.getPublicKeyPem(), jwtProps.getPublicKeyPath());

        if (privPem != null && pubPem != null) {
            this.privateKey = PemKeyUtils.parsePrivateKey(privPem);
            this.publicKey = PemKeyUtils.parsePublicKey(pubPem);
        } else if (jwtProps.isAllowEphemeralTestKey()) {
            KeyPair pair = generateEphemeralRsaKeyPair();
            this.publicKey = (RSAPublicKey) pair.getPublic();
            this.privateKey = (RSAPrivateKey) pair.getPrivate();
        } else {
            throw new IllegalStateException(
                    "Asymmetric RSA keypair required in non-test environments. Configure ORDERFLOW_JWT_PRIVATE_KEY_PATH and ORDERFLOW_JWT_PUBLIC_KEY_PATH.");
        }

        this.rsaJwk = new RSAKey.Builder(this.publicKey)
                .privateKey(this.privateKey)
                .keyUse(KeyUse.SIGNATURE)
                .keyID(authProps.getKeyId())
                .build();
        this.publicJwkSet = new JWKSet(this.rsaJwk.toPublicJWK());

        JWKSource<SecurityContext> jwkSource = new JWKSource<>() {
            @Override
            public List<JWK> get(JWKSelector jwkSelector, SecurityContext context) throws KeySourceException {
                return jwkSelector.select(new JWKSet(rsaJwk));
            }
        };
        this.jwtEncoder = new NimbusJwtEncoder(jwkSource);
    }

    public RSAPublicKey getPublicKey() {
        return publicKey;
    }

    public JwtEncoder getJwtEncoder() {
        return jwtEncoder;
    }

    public Map<String, Object> getPublicJwkSetJson() {
        return publicJwkSet.toJSONObject(true);
    }

    private KeyPair generateEphemeralRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("RSA algorithm unavailable", ex);
        }
    }
}
