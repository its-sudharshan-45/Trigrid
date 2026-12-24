package com.trigrid.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class SensitiveDataMaskerTest {

    private final DefaultSensitiveDataMasker masker = new DefaultSensitiveDataMasker();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SensitiveJsonMasker jsonMasker = new SensitiveJsonMasker(masker, objectMapper);

    @Test
    void masksBearerAndBasicSchemes() {
        assertThat(masker.maskText("Authorization: Bearer abc123def"))
                .doesNotContain("abc123def")
                .contains("***");
        assertThat(masker.maskText("Authorization: Basic dXNlcjpwYXNz"))
                .contains("***")
                .doesNotContain("dXNlcjpwYXNz");
    }

    @Test
    void masksJwtWebhookTokenAndQuerySecrets() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signaturepart";
        assertThat(masker.maskText("token=" + jwt)).doesNotContain(jwt).contains("***");
        assertThat(masker.maskText("see trg_ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ab now"))
                .doesNotContain("trg_")
                .contains("***");
        assertThat(masker.maskText("https://x.test/cb?api_key=sekrit&ok=1"))
                .doesNotContain("sekrit")
                .contains("ok=1");
    }

    @Test
    void leavesOrdinaryTextUntouched() {
        assertThat(masker.maskText("User registered with email a@b.com"))
                .isEqualTo("User registered with email a@b.com");
        assertThat(masker.maskText(null)).isNull();
    }

    @Test
    void jsonMaskerRedactsSensitiveKeysRecursively() throws Exception {
        JsonNode input = objectMapper.readTree("""
                {
                  "email": "a@b.com",
                  "password": "hunter2",
                  "nested": { "authorization": "Bearer abc", "count": 3 },
                  "note": "password=hunter2 in text"
                }
                """);

        JsonNode masked = jsonMasker.maskNode(input);

        assertThat(masked.get("email").asText()).isEqualTo("a@b.com");
        assertThat(masked.get("password").asText()).isEqualTo("***");
        assertThat(masked.get("nested").get("authorization").asText()).isEqualTo("***");
        assertThat(masked.get("nested").get("count").asInt()).isEqualTo(3);
        assertThat(masked.get("note").asText()).doesNotContain("hunter2");
        // Original tree is not mutated.
        assertThat(input.get("password").asText()).isEqualTo("hunter2");
    }
}
