package com.trigrid.trigger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Phase 7: verifies {@code X-Trigrid-Signature: sha256=<hex>} over
 * {@code timestamp + "." + rawPayload} (raw body bytes for POST, raw query
 * string for GET) per docs/07 §7.2. Comparison is constant-time; timestamps
 * outside ±5 minutes are rejected (anti-replay).
 */
@Component
public class WebhookSignatureVerifier {

    public static final Duration MAX_SKEW = Duration.ofMinutes(5);
    static final String SIGNATURE_PREFIX = "sha256=";

    private final Clock clock;

    public WebhookSignatureVerifier(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public boolean verify(String timestampHeader, String signatureHeader, String secret, byte[] rawPayload) {
        if (timestampHeader == null || signatureHeader == null || secret == null || secret.isBlank()) {
            return false;
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader.trim());
        } catch (NumberFormatException ex) {
            return false;
        }
        long nowSeconds = clock.instant().getEpochSecond();
        if (Math.abs(nowSeconds - timestamp) > MAX_SKEW.toSeconds()) {
            return false;
        }
        String provided = signatureHeader.trim();
        if (provided.startsWith(SIGNATURE_PREFIX)) {
            provided = provided.substring(SIGNATURE_PREFIX.length());
        }
        provided = provided.trim().toLowerCase();
        if (provided.isEmpty() || provided.length() % 2 != 0) {
            return false;
        }
        byte[] providedBytes;
        try {
            providedBytes = HexFormat.of().parseHex(provided);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        byte[] expected = sign(timestampHeader.trim(), secret, rawPayload);
        return MessageDigest.isEqual(expected, providedBytes);
    }

    static byte[] sign(String timestamp, String secret, byte[] rawPayload) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(
                    secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(rawPayload == null ? new byte[0] : rawPayload);
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 is not available.", ex);
        }
    }
}
