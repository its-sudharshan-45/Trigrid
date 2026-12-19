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

    public record RateLimitProperties(boolean enabled) {}

    public record AiProperties(String apiKey, String model) {}
}

