package com.payrail.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs webhook bodies so merchants can verify a request really came from PayRail
 * and was not modified. Header format (same idea as Stripe):
 *
 *   PayRail-Signature: t=1734100000,v1=<hex HMAC-SHA256(secret, "1734100000." + body)>
 *
 * Including the timestamp lets the merchant reject old, replayed requests.
 */
public final class WebhookSigner {

    private WebhookSigner() {
    }

    public static String header(String secret, long timestampSeconds, String body) {
        return "t=" + timestampSeconds + ",v1=" + hmac(secret, timestampSeconds + "." + body);
    }

    public static String hmac(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot sign webhook", e);
        }
    }
}
