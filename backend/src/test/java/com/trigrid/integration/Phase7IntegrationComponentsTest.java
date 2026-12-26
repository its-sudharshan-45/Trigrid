package com.trigrid.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.util.DefaultSensitiveDataMasker;
import com.trigrid.common.util.SensitiveJsonMasker;
import com.trigrid.integration.auth.ApiKeyAuthenticator;
import com.trigrid.integration.auth.BearerTokenAuthenticator;
import com.trigrid.integration.auth.NoneAuthenticator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class Phase7IntegrationComponentsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID EXECUTION = UUID.randomUUID();

    @Test
    void recorderSanitizeMasksUrlQuerySecretsAndUserinfo() {
        IntegrationRequestRecorder recorder = new IntegrationRequestRecorder(
                mock(IntegrationRequestRepository.class),
                new SensitiveJsonMasker(new DefaultSensitiveDataMasker(), objectMapper));
        IntegrationRequestRecord raw = new IntegrationRequestRecord(
                OWNER, "OUTBOUND", IntegrationRequestRecord.KIND_HTTP_REQUEST, null, EXECUTION, "n1", null,
                "POST", "https://user:pass@93.184.216.34/hook?token=abc123&x=1", null, false, false,
                null, null, null, 1L, 1, null);
        var sanitized = recorder.sanitize(raw);
        assertThat(sanitized.url()).doesNotContain("abc123").doesNotContain("pass");
        assertThat(sanitized.url()).contains("x=1");
    }

    @Test
    void authenticatorsApplyExpectedHeaders() {
        Map<String, String> headers = new HashMap<>();
        new BearerTokenAuthenticator().apply(() -> "tok-1", null, headers);
        assertThat(headers).containsEntry("Authorization", "Bearer tok-1");

        headers.clear();
        new ApiKeyAuthenticator().apply(() -> "key-1", "X-Api-Key", headers);
        assertThat(headers).containsEntry("X-Api-Key", "key-1");

        headers.clear();
        boolean[] decrypted = {false};
        new NoneAuthenticator().apply(() -> {
            decrypted[0] = true;
            return "unused";
        }, null, headers);
        assertThat(headers).isEmpty();
        assertThat(decrypted[0]).isFalse();
    }

    @Test
    void providerRegistryExposesHttpApiAndSmtpMetadata() {
        IntegrationProviderRegistry registry = new IntegrationProviderRegistry(
                List.of(new HttpApiIntegrationProvider(), new SmtpIntegrationProvider()));
        assertThat(registry.all()).extracting(IntegrationProvider::type)
                .containsExactlyInAnyOrder(IntegrationType.HTTP_API, IntegrationType.SMTP);
        assertThat(registry.find(IntegrationType.HTTP_API)).isPresent();
        assertThat(registry.find(IntegrationType.HTTP_API).orElseThrow().authTypes())
                .containsExactly("BEARER", "API_KEY", "NONE");
    }
}
