package com.billingengine.auth.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Generates and SHA-256 hashes application API keys so plaintext secrets are never stored.
 */
public final class ApiKeyHasher {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private ApiKeyHasher() {}

    public static GeneratedKey generate() {
        byte[] prefixBytes = new byte[4];
        byte[] secretBytes = new byte[16];
        SECURE_RANDOM.nextBytes(prefixBytes);
        SECURE_RANDOM.nextBytes(secretBytes);

        String prefix = "be_live_" + HEX.formatHex(prefixBytes);
        String rawKey = prefix + "_" + HEX.formatHex(secretBytes);
        return new GeneratedKey(rawKey, prefix, sha256(rawKey));
    }

    public static String sha256(String rawKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(rawKey.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public record GeneratedKey(String rawKey, String prefix, String keyHash) {}
}
