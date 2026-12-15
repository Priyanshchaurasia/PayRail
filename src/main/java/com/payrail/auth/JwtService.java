package com.payrail.auth;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import tools.jackson.databind.ObjectMapper;

/**
 * A minimal JWT (JSON Web Token) implementation using HS256, written by hand so
 * you can see exactly how it works. A JWT has three Base64URL parts:
 *
 *   header.payload.signature
 *   {"alg":"HS256","typ":"JWT"} . {"sub":"<merchantId>","exp":1734100000} . HMAC-SHA256(header.payload, secret)
 *
 * Anyone can read the payload, but only the server (which knows the secret) can
 * produce a valid signature, so the server can trust "sub" without a DB lookup.
 * In production you would normally use a library such as jjwt or Spring Security.
 */
@Service
public class JwtService {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    private static final String HEADER = B64.encodeToString(
            "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final byte[] secret;
    private final Duration ttl;
    private final ObjectMapper json;
    private final Clock clock;

    public JwtService(@Value("${payrail.jwt.secret}") String secret,
                      @Value("${payrail.jwt.ttl:PT12H}") Duration ttl,
                      ObjectMapper json) {
        if (secret.length() < 32) {
            throw new IllegalStateException("payrail.jwt.secret must be at least 32 characters");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
        this.json = json;
        this.clock = Clock.systemUTC();
    }

    public String issue(UUID merchantId) {
        long exp = clock.instant().plus(ttl).getEpochSecond();
        String payload = B64.encodeToString(json.writeValueAsBytes(
                Map.of("sub", merchantId.toString(), "exp", exp)));
        String unsigned = HEADER + "." + payload;
        return unsigned + "." + sign(unsigned);
    }

    /** Returns the merchant id if the token is well formed, correctly signed and not expired. */
    public Optional<UUID> verify(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3 || !parts[0].equals(HEADER)) {
                return Optional.empty();
            }
            String expected = sign(parts[0] + "." + parts[1]);
            if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    parts[2].getBytes(StandardCharsets.UTF_8))) {
                return Optional.empty();
            }
            Map<?, ?> claims = json.readValue(B64D.decode(parts[1]), Map.class);
            long exp = ((Number) claims.get("exp")).longValue();
            if (clock.instant().getEpochSecond() >= exp) {
                return Optional.empty();
            }
            return Optional.of(UUID.fromString((String) claims.get("sub")));
        } catch (RuntimeException e) {
            return Optional.empty(); // any parsing problem = invalid token
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return B64.encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("Cannot sign JWT", e);
        }
    }
}
