package com.trigrid.integration.auth;

import com.trigrid.integration.IntegrationAuthenticator;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** No authentication headers are applied. */
@Component
public class NoneAuthenticator implements IntegrationAuthenticator {

    @Override
    public String authType() {
        return "NONE";
    }

    @Override
    public void apply(Supplier<String> secretSupplier, String apiKeyHeader, Map<String, String> headers) {
        // Intentionally applies nothing and never decrypts a secret.
    }
}
