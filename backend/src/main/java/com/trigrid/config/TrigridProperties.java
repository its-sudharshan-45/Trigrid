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

    public record EncryptionProperties(String key, int keyVersion) {}

    public record RateLimitProperties(boolean enabled, Integer webhookPerMinute) {

        public RateLimitProperties {
            webhookPerMinute = webhookPerMinute == null || webhookPerMinute < 1
                    ? 60
                    : Math.min(webhookPerMinute, 100_000);
        }

        public RateLimitProperties(boolean enabled) {
            this(enabled, 60);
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

