package com.trigrid.integration;

import java.util.Map;
import java.util.function.Supplier;

/**
 * Phase 7: applies integration authentication to outbound headers. The secret
 * supplier decrypts lazily (only for auth types that need it) and its value
 * must never be logged. New auth schemes (e.g. OAuth2) implement this
 * interface and register as a Spring component.
 */
public interface IntegrationAuthenticator {

    String authType();

    void apply(Supplier<String> secretSupplier, String apiKeyHeader, Map<String, String> headers);
}
