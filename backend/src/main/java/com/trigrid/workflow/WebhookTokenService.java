package com.trigrid.workflow;

import com.trigrid.config.TrigridProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Generates webhook capability tokens and builds their public URLs.
 *
 * <p>Tokens contain 32 bytes from {@link SecureRandom}, encoded as URL-safe
 * Base64 and prefixed with {@code trg_}. Only the SHA-256 hex digest is ever
 * persisted; the plaintext token is returned once to the caller and is never
 * logged.</p>
 */
@Component
public class WebhookTokenService {

    static final String TOKEN_PREFIX = "trg_";
    static final int TOKEN_BYTES = 32;
    private static final String DEFAULT_BASE_URL = "http://localhost:8080";
    private static final String WEBHOOK_PATH = "/api/webhooks/";

    private final SecureRandom secureRandom;
    private final String publicBaseUrl;

    public WebhookTokenService(SecureRandom secureRandom, TrigridProperties properties) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
        String configuredBaseUrl = properties == null ? null : properties.publicBaseUrl();
        this.publicBaseUrl = normalizeBaseUrl(configuredBaseUrl);
    }

    public GeneratedToken generate() {
        byte[] randomBytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(randomBytes);
        String token = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        return new GeneratedToken(token, hash(token));
    }

    public String webhookUrl(String token) {
        Objects.requireNonNull(token, "token");
        return publicBaseUrl + WEBHOOK_PATH + token;
    }

    public static String hash(String token) {
        Objects.requireNonNull(token, "token");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available.", ex);
        }
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return DEFAULT_BASE_URL;
        }
        String trimmed = baseUrl.trim();
        int end = trimmed.length();
        while (end > 0 && trimmed.charAt(end - 1) == '/') {
            end--;
        }
        return end == 0 ? DEFAULT_BASE_URL : trimmed.substring(0, end);
    }

    public record GeneratedToken(String token, String tokenHash) {}
}
