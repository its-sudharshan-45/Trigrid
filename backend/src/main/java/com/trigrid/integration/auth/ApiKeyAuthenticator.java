package com.trigrid.integration.auth;

import com.trigrid.integration.IntegrationAuthenticator;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Applies the secret under a configurable API-key header. */
@Component
public class ApiKeyAuthenticator implements IntegrationAuthenticator {

    @Override
    public String authType() {
        return "API_KEY";
    }

    @Override
    public void apply(Supplier<String> secretSupplier, String apiKeyHeader, Map<String, String> headers) {
        String header = apiKeyHeader == null || apiKeyHeader.isBlank() ? "X-API-Key" : apiKeyHeader;
        headers.put(header, secretSupplier.get());
    }
}
