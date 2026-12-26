package com.trigrid.integration.auth;

import com.trigrid.integration.IntegrationAuthenticator;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Applies {@code Authorization: Bearer <secret>}. */
@Component
public class BearerTokenAuthenticator implements IntegrationAuthenticator {

    @Override
    public String authType() {
        return "BEARER";
    }

    @Override
    public void apply(Supplier<String> secretSupplier, String apiKeyHeader, Map<String, String> headers) {
        headers.put("Authorization", "Bearer " + secretSupplier.get());
    }
}
