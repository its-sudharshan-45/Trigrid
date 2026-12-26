package com.trigrid.integration;

import java.util.List;
import org.springframework.stereotype.Component;

/** Phase 7: metadata for generic HTTP API integrations (bearer / API key / none). */
@Component
public class HttpApiIntegrationProvider implements IntegrationProvider {

    @Override
    public IntegrationType type() {
        return IntegrationType.HTTP_API;
    }

    @Override
    public String displayName() {
        return "HTTP API";
    }

    @Override
    public String description() {
        return "Call an external HTTP API with bearer-token or API-key authentication.";
    }

    @Override
    public List<String> authTypes() {
        return List.of("BEARER", "API_KEY", "NONE");
    }

    @Override
    public boolean requiresSecret() {
        return true;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return List.of(
                new FieldDescriptor("baseUrl", "Base URL", "url", true, "e.g. https://api.example.com"),
                new FieldDescriptor("authType", "Authentication", "select", false, "BEARER, API_KEY or NONE"),
                new FieldDescriptor("apiKeyHeader", "API key header", "text", false,
                        "Header used for API_KEY auth (default X-API-Key)"));
    }
}
