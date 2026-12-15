package com.payrail.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Secret API keys look like: sk_test_4f9a1c2b_<32 random hex chars>
 *
 * We store only:
 *  - the prefix (sk_test_4f9a1c2b) so we can find the merchant quickly and show it in the dashboard
 *  - a SHA-256 hash of the whole key, so a database leak does not leak usable keys.
 *
 * SHA-256 (not BCrypt) is fine here because keys are long random strings, not
 * human passwords, so brute-forcing them is impossible anyway, and checking
 * must be fast because it happens on every API call.
 */
public final class ApiKeys {

    public static final String PREFIX = "sk_test_";
    private static final SecureRandom RANDOM = new SecureRandom();

    private ApiKeys() {
    }

    public record Generated(String fullKey, String prefix, String hash) {
    }

    public static Generated generate() {
        String id = randomHex(4);       // 8 hex chars, part of the public prefix
        String secret = randomHex(16);  // 32 hex chars, the secret part
        String prefix = PREFIX + id;
        String fullKey = prefix + "_" + secret;
        return new Generated(fullKey, prefix, sha256(fullKey));
    }

    /** The prefix is everything before the last underscore. Returns null if the key is malformed. */
    public static String prefixOf(String fullKey) {
        if (fullKey == null || !fullKey.startsWith(PREFIX)) {
            return null;
        }
        int lastUnderscore = fullKey.lastIndexOf('_');
        return lastUnderscore > PREFIX.length() ? fullKey.substring(0, lastUnderscore) : null;
    }

    /** Constant-time comparison so attackers can't learn the hash byte by byte from response timing. */
    public static boolean matches(String fullKey, String storedHash) {
        return MessageDigest.isEqual(
                sha256(fullKey).getBytes(StandardCharsets.UTF_8),
                storedHash.getBytes(StandardCharsets.UTF_8));
    }

    public static String randomHex(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return HexFormat.of().formatHex(buf);
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
