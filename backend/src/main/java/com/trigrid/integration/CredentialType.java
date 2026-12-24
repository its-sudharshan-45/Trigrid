package com.trigrid.integration;

/** Credential kinds stored encrypted in {@code trigrid.credentials}. */
public enum CredentialType {
    SMTP_PASSWORD,
    API_KEY,
    BEARER_TOKEN,
    BASIC_AUTH
}
