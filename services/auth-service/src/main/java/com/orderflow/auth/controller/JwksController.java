package com.orderflow.auth.controller;

import com.orderflow.auth.security.RsaKeyProvider;
import com.orderflow.common.contract.CorrelationConstants;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Publishes the active RS256 public key set in standard JWKS format.
 */
@RestController
public class JwksController {

    private final RsaKeyProvider keyProvider;

    public JwksController(RsaKeyProvider keyProvider) {
        this.keyProvider = keyProvider;
    }

    @GetMapping({
            "/.well-known/jwks.json",
            CorrelationConstants.API_V1_PREFIX + "/auth/.well-known/jwks.json"
    })
    public Map<String, Object> jwks() {
        return keyProvider.getPublicJwkSetJson();
    }
}
