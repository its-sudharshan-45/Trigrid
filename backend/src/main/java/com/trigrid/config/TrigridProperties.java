package com.trigrid.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "trigrid")
public record TrigridProperties(
        String queue,
        String publicBaseUrl,
        CorsProperties cors,
        JwtProperties jwt,
        EncryptionProperties encryption,
        RateLimitProperties rateLimits,
        AiProperties ai) {

    public record CorsProperties(List<String> allowedOrigins) {}

    public record JwtProperties(String secret, long accessTtlMinutes, String issuer) {}

    /**
     * @param previousKey optional prior AES key (Phase 12 rotation support): ciphertexts
     *                    encrypted before rotation stay decryptable while new writes use
     *                    {@code key}. Blank/null means no prior key is retained.
     */
    // No convenience constructor here on purpose: a secondary constructor makes
    // Spring's nested-record binder mis-bind `key` in @SpringBootTest contexts.
    // Manual/test construction uses the canonical constructor (previousKey=null).
    public record EncryptionProperties(String key, int keyVersion, String previousKey) {}

    public record RateLimitProperties(boolean enabled, Integer webhookPerMinute, Integer authPerMinute) {

        public RateLimitProperties {
            webhookPerMinute = webhookPerMinute == null || webhookPerMinute < 1
                    ? 60
                    : Math.min(webhookPerMinute, 100_000);
            authPerMinute = authPerMinute == null || authPerMinute < 1
                    ? 10
                    : Math.min(authPerMinute, 10_000);
        }

        public RateLimitProperties(boolean enabled) {
            this(enabled, 60, 10);
        }

        public RateLimitProperties(boolean enabled, Integer webhookPerMinute) {
            this(enabled, webhookPerMinute, 10);
        }
    }

    /**
     * Phase 9 AI provider configuration (all externalized; empty key/model means
     * AI features are disabled and workflow execution is unaffected). The
     * provider is any OpenAI-compatible chat-completions endpoint.
     */
    public record AiProperties(
            String apiKey,
            String model,
            String baseUrl,
            Long timeoutSeconds,
            Integer maxRetries,
            Integer requestsPerMinute) {

        public AiProperties {
            baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://api.openai.com/v1" : baseUrl.trim();
            timeoutSeconds = timeoutSeconds == null ? 30L : Math.max(1L, Math.min(120L, timeoutSeconds));
            maxRetries = maxRetries == null ? 2 : Math.max(0, Math.min(3, maxRetries));
            requestsPerMinute = requestsPerMinute == null || requestsPerMinute < 1
                    ? 10
                    : Math.min(requestsPerMinute, 1000);
        }

        public boolean configured() {
            return apiKey != null && !apiKey.isBlank() && model != null && !model.isBlank();
        }
    }
}

