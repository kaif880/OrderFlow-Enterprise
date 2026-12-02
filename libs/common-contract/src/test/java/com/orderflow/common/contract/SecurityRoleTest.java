package com.orderflow.common.contract;

import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityRoleTest {

    @Test
    void roleMappingHandlesCanonicalNamesCaseInsensitively() {
        assertThat(SecurityRole.values()).hasSize(5);
        assertThat(SecurityRole.fromString("admin")).contains(SecurityRole.ADMIN);
        assertThat(SecurityRole.fromString(" ROLE_INVENTORY_MANAGER ")).contains(SecurityRole.INVENTORY_MANAGER);
        assertThat(SecurityRole.fromString("OPERATIONS_MANAGER")).contains(SecurityRole.OPERATIONS_MANAGER);
        assertThat(SecurityRole.ADMIN.authority()).isEqualTo("ROLE_ADMIN");
        assertThat(SecurityRole.fromString("UNKNOWN_ROLE")).isEmpty();
        assertThat(SecurityRole.fromString(null)).isEmpty();
    }

    @Test
    void revocationKeysBuildIsolatedNamespaces() {
        assertThat(RevocationKeys.jtiKey("abc")).isEqualTo("orderflow:auth:revoked:jti:abc");
        assertThat(RevocationKeys.sessionKey("sid-1")).isEqualTo("orderflow:auth:revoked:session:sid-1");
        assertThat(RevocationKeys.userMinIatKey("u-1")).isEqualTo("orderflow:auth:user:min_iat:u-1");
        assertThat(RevocationKeys.loginRateLimitKey("127.0.0.1", "a@b.c"))
                .isEqualTo("orderflow:auth:ratelimit:login:127.0.0.1:a@b.c");
    }

    @Test
    void pemKeyUtilsParsesPublicAndPrivateKeysAndRejectsInvalidInput() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();

        String pubPem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        String privPem = "-----BEGIN " + "PRIVATE KEY-----\n"
                + Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END " + "PRIVATE KEY-----";

        assertThat(PemKeyUtils.parsePublicKey(pubPem).getModulus()).isNotNull();
        assertThat(PemKeyUtils.parsePrivateKey(privPem).getModulus()).isNotNull();
        assertThatThrownBy(() -> PemKeyUtils.parsePublicKey("not-a-valid-pem"))
                .isInstanceOf(IllegalStateException.class);
    }
}
