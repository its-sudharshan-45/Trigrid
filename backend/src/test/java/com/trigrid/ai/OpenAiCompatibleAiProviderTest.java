package com.trigrid.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.trigrid.config.TrigridProperties;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleAiProviderTest {

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private volatile int failuresBeforeSuccess = 0;
    private volatile int statusToReturn = 200;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            int attempt = requests.incrementAndGet();
            // Drain request body.
            exchange.getRequestBody().readAllBytes();
            int status = attempt <= failuresBeforeSuccess ? 500 : statusToReturn;
            String body = status == 200
                    ? "{\"choices\":[{\"message\":{\"content\":\"{\\\"ok\\\":true}\"}}]}"
                    : "{\"error\":{\"message\":\"boom-secret-should-not-surface\"}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private OpenAiCompatibleAiProvider provider(int maxRetries) {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        return new OpenAiCompatibleAiProvider(
                new TrigridProperties.AiProperties("test-key", "test-model", baseUrl, 5L, maxRetries, 10),
                new ObjectMapper(), java.net.http.HttpClient.newHttpClient());
    }

    @Test
    void retriesTransient500ThenSucceeds() {
        failuresBeforeSuccess = 2;

        var result = provider(2).complete(List.of(new AiProvider.Message("user", "hi")));

        assertThat(result.content()).contains("ok");
        assertThat(requests.get()).isEqualTo(3);
    }

    @Test
    void doesNotRetryClientError_andDoesNotLeakProviderBody() {
        statusToReturn = 400;

        assertThatThrownBy(() -> provider(2).complete(List.of(new AiProvider.Message("user", "hi"))))
                .isInstanceOf(AiProviderException.class)
                .satisfies(ex -> {
                    assertThat(((AiProviderException) ex).statusCode()).isEqualTo(400);
                    assertThat(ex.getMessage()).doesNotContain("boom-secret");
                    assertThat(ex.getMessage()).doesNotContain("test-key");
                });
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    void exhaustsRetriesOnPersistentFailure() {
        failuresBeforeSuccess = 10;

        assertThatThrownBy(() -> provider(1).complete(List.of(new AiProvider.Message("user", "hi"))))
                .isInstanceOf(AiProviderException.class);
        assertThat(requests.get()).isEqualTo(2);
    }
}
