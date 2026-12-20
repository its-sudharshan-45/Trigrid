package com.trigrid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Guards frontend/backend contract drift.
 *
 * <p>The live springdoc output must match the committed {@code frontend/openapi.json}.
 * Run {@code mvn -o verify -Dopenapi.update=true} after intentional API contract changes to
 * refresh that file, then regenerate frontend types with {@code npm run gen:api}.</p>
 */
class OpenApiContractIT extends IntegrationTestBase {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void apiDocsMatchCommittedFrontendContract() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        JsonNode liveSpec = objectMapper.readTree(body);
        assertThat(liveSpec.path("openapi").asText()).startsWith("3.");
        assertThat(liveSpec.path("paths").has("/api/auth/register")).isTrue();
        assertThat(liveSpec.path("paths").has("/api/auth/login")).isTrue();
        assertThat(liveSpec.path("paths").has("/api/auth/me")).isTrue();
        assertThat(liveSpec.path("paths").has("/api/users/me")).isTrue();
        assertThat(liveSpec.path("paths").has("/api/users/me/password")).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows/get").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows/post").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}/get").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}/put").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}/delete").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1activate/post").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1deactivate/post").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1versions/get").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1versions~1{n}/get").isObject()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1versions~1{n}~1restore/post").isObject())
                .isTrue();
        assertThat(liveSpec.path("components").path("securitySchemes").path("bearerAuth").path("scheme").asText())
                .isEqualTo("bearer");
        assertThat(liveSpec.at("/paths/~1api~1auth~1me/get/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1users~1me/put/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows/get/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows/post/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}/get/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}/put/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}/delete/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1activate/post/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1deactivate/post/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1versions/get/security").isArray()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1versions~1{n}/get/security").isArray())
                .isTrue();
        assertThat(liveSpec.at("/paths/~1api~1workflows~1{id}~1versions~1{n}~1restore/post/security")
                        .isArray())
                .isTrue();
        assertThat(liveSpec.at("/paths/~1api~1auth~1login/post/security").isMissingNode()).isTrue();
        assertThat(liveSpec.at("/paths/~1api~1auth~1register/post/security").isMissingNode()).isTrue();

        Path specPath = Path.of("..", "frontend", "openapi.json").toAbsolutePath().normalize();
        if (Boolean.getBoolean("openapi.update")) {
            Files.createDirectories(specPath.getParent());
            Files.writeString(
                    specPath,
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(liveSpec)
                            + System.lineSeparator(),
                    StandardCharsets.UTF_8);
        }

        assertThat(specPath)
                .as("frontend/openapi.json must exist; run mvn verify -Dopenapi.update=true")
                .exists();
        JsonNode committedSpec = objectMapper.readTree(Files.readString(specPath, StandardCharsets.UTF_8));
        assertThat(liveSpec)
                .as("Live /v3/api-docs differs from frontend/openapi.json. Regenerate the spec and run npm run gen:api.")
                .isEqualTo(committedSpec);
    }
}
