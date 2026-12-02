package com.orderflow.common.contract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Utility for parsing PKCS#8 RSA private keys and X.509 RSA public keys from PEM strings or files.
 */
public final class PemKeyUtils {

    private PemKeyUtils() {
    }

    public static String loadPemContent(String inlinePem, String filePath) {
        if (inlinePem != null && !inlinePem.isBlank()) {
            return inlinePem.replace("\\n", "\n").trim();
        }
        if (filePath != null && !filePath.isBlank()) {
            try {
                return Files.readString(Path.of(filePath.trim()), StandardCharsets.UTF_8).trim();
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to read PEM key file at configured path", ex);
            }
        }
        return null;
    }

    public static RSAPublicKey parsePublicKey(String pem) {
        try {
            byte[] der = decodePem(pem, "PUBLIC KEY");
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            return (RSAPublicKey) keyFactory.generatePublic(new X509EncodedKeySpec(der));
        } catch (NoSuchAlgorithmException | InvalidKeySpecException | IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid RSA public key PEM configuration", ex);
        }
    }

    public static RSAPrivateKey parsePrivateKey(String pem) {
        try {
            byte[] der = decodePem(pem, "PRIVATE KEY");
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            return (RSAPrivateKey) keyFactory.generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (NoSuchAlgorithmException | InvalidKeySpecException | IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid RSA private key PEM configuration", ex);
        }
    }

    private static byte[] decodePem(String pem, String expectedType) {
        if (pem == null || pem.isBlank()) {
            throw new IllegalArgumentException("Missing PEM content for " + expectedType);
        }
        String normalized = pem
                .replace("-----BEGIN " + expectedType + "-----", "")
                .replace("-----END " + expectedType + "-----", "")
                .replaceAll("\\s+", "");
        return Base64.getDecoder().decode(normalized);
    }
}
