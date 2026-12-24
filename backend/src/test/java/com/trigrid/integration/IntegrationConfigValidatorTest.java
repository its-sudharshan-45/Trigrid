package com.trigrid.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ValidationException;
import org.junit.jupiter.api.Test;

class IntegrationConfigValidatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void validSmtpConfigRequiresPasswordCredential() throws Exception {
        var config = objectMapper.readTree("""
                {
                  "host": "smtp.example.com",
                  "port": 587,
                  "startTls": true,
                  "username": "no-reply@example.com",
                  "fromAddress": "no-reply@example.com",
                  "fromName": "Trigrid"
                }
                """);

        var validated = IntegrationConfigValidator.validate(IntegrationType.SMTP, config);

        assertThat(validated.credentialType()).isEqualTo(CredentialType.SMTP_PASSWORD);
        assertThat(validated.config().get("host").asText()).isEqualTo("smtp.example.com");
    }

    @Test
    void smtpConfigRejectsMissingHostAndBadPort() throws Exception {
        var config = objectMapper.readTree("""
{ "port": 70000 }
""");

        assertThatThrownBy(() -> IntegrationConfigValidator.validate(IntegrationType.SMTP, config))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void secretInsideConfigIsRejected() throws Exception {
        var config = objectMapper.readTree("""
                {
                  "host": "smtp.example.com",
                  "port": 587,
                  "startTls": true,
                  "username": "u@example.com",
                  "fromAddress": "u@example.com",
                  "password": "plain-secret"
                }
                """);

        assertThatThrownBy(() -> IntegrationConfigValidator.validate(IntegrationType.SMTP, config))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void httpApiNoneAuthNeedsNoCredentialAndBearerDoes() throws Exception {
        var none = objectMapper.readTree("""
                { "baseUrl": "https://api.example.com", "authType": "NONE" }
                """);
        assertThat(IntegrationConfigValidator.validate(IntegrationType.HTTP_API, none).credentialType())
                .isNull();

        var bearer = objectMapper.readTree("""
                { "baseUrl": "https://api.example.com", "authType": "BEARER" }
                """);
        assertThat(IntegrationConfigValidator.validate(IntegrationType.HTTP_API, bearer).credentialType())
                .isEqualTo(CredentialType.BEARER_TOKEN);
    }

    @Test
    void httpApiRejectsNonHttpBaseUrlAndSensitiveApiKeyHeader() throws Exception {
        var ftp = objectMapper.readTree("""
                { "baseUrl": "ftp://api.example.com", "authType": "NONE" }
                """);
        assertThatThrownBy(() -> IntegrationConfigValidator.validate(IntegrationType.HTTP_API, ftp))
                .isInstanceOf(ValidationException.class);

        var badHeader = objectMapper.readTree("""
                { "baseUrl": "https://api.example.com", "authType": "API_KEY", "apiKeyHeader": "Authorization" }
                """);
        assertThatThrownBy(() -> IntegrationConfigValidator.validate(IntegrationType.HTTP_API, badHeader))
                .isInstanceOf(ValidationException.class);
    }
}
