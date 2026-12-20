package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.trigrid.config.TrigridProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class WebhookTokenServiceTest {

    @Test
    void generate_uses32SecureRandomBytes_urlSafeBase64Prefix_andReturnsSha256HexHash() {
        SecureRandom secureRandom = mock(SecureRandom.class);
        doAnswer(invocation -> {
            byte[] bytes = invocation.getArgument(0);
            assertThat(bytes).hasSize(32);
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = (byte) i;
            }
            return null;
        }).when(secureRandom).nextBytes(org.mockito.ArgumentMatchers.any(byte[].class));

        WebhookTokenService service = new WebhookTokenService(secureRandom, properties("https://api.trigrid.app"));
        WebhookTokenService.GeneratedToken generated = service.generate();

        verify(secureRandom).nextBytes(org.mockito.ArgumentMatchers.any(byte[].class));
        assertThat(generated.token()).startsWith("trg_").doesNotContain("=").doesNotContain("+").doesNotContain("/");
        assertThat(generated.token()).matches("trg_[A-Za-z0-9_-]{43}");
        assertThat(generated.tokenHash()).matches("[0-9a-f]{64}");
        assertThat(generated.tokenHash()).isEqualTo(WebhookTokenService.hash(generated.token()));
        assertThat(generated.tokenHash()).isNotEqualTo(generated.token());
    }

    @Test
    void generate_producesDistinctTokensWithRealSecureRandom() {
        WebhookTokenService service = new WebhookTokenService(new SecureRandom(), properties(null));

        WebhookTokenService.GeneratedToken first = service.generate();
        WebhookTokenService.GeneratedToken second = service.generate();

        assertThat(first.token()).isNotEqualTo(second.token());
        assertThat(first.tokenHash()).isNotEqualTo(second.tokenHash());
        assertThat(first.token()).matches("trg_[A-Za-z0-9_-]{43}");
        assertThat(second.token()).matches("trg_[A-Za-z0-9_-]{43}");
    }

    @Test
    void hash_matchesSha256HexVector() {
        assertThat(WebhookTokenService.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void hash_rejectsNullToken() {
        assertThatThrownBy(() -> WebhookTokenService.hash(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void hash_matchesIndependentMessageDigestComputation() throws Exception {
        String token = "trg_8Zc3-test_token";

        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8));

        assertThat(WebhookTokenService.hash(token)).isEqualTo(HexFormat.of().formatHex(digest));
    }

    @Test
    void webhookUrl_buildsPublicBaseUrlWithWebhookPath_andStripsTrailingSlashes() {
        WebhookTokenService service =
                new WebhookTokenService(new SecureRandom(), properties("  https://api.trigrid.app///  "));

        assertThat(service.webhookUrl("trg_abc")).isEqualTo("https://api.trigrid.app/api/webhooks/trg_abc");
    }

    @Test
    void webhookUrl_usesDefaultBaseUrlWhenPropertyMissingBlankOrOnlySlashes() {
        for (String configured : new String[] {null, "", "   ", "/", "///"}) {
            WebhookTokenService service =
                    new WebhookTokenService(new SecureRandom(), properties(configured));

            assertThat(service.webhookUrl("trg_abc"))
                    .as("configured=%s", configured)
                    .isEqualTo("http://localhost:8080/api/webhooks/trg_abc");
        }
    }

    @Test
    void webhookUrl_rejectsNullToken() {
        WebhookTokenService service = new WebhookTokenService(new SecureRandom(), properties(null));

        assertThatThrownBy(() -> service.webhookUrl(null)).isInstanceOf(NullPointerException.class);
    }

    private static TrigridProperties properties(String publicBaseUrl) {
        return new TrigridProperties(
                "inprocess", publicBaseUrl, null, null, null, null, null);
    }
}
