package com.trigrid.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.IntegrationTestBase;
import com.trigrid.auth.JwtService;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end tests for integration CRUD: write-only secrets, encryption at
 * rest, duplicate-name conflicts, and cross-owner isolation.
 */
class IntegrationApiIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    private static final String SECRET = "smtp-password-here";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtService jwtService;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute(
                "TRUNCATE TABLE trigrid.integrations, trigrid.credentials, trigrid.users CASCADE");
    }

    @Test
    void createSmtp_encryptsSecretAtRestAndNeverReturnsIt() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);

        MvcResult created = mockMvc.perform(post("/api/integrations")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(smtpBody("Company SMTP", SECRET))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("Company SMTP"))
                .andExpect(jsonPath("$.data.type").value("SMTP"))
                .andExpect(jsonPath("$.data.hasSecret").value(true))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andReturn();

        String body = created.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain(SECRET).doesNotContain("secret");

        UUID integrationId = UUID.fromString(parse(created).path("data").path("id").asText());
        String encrypted = jdbcTemplate.queryForObject(
                "SELECT secret_encrypted FROM trigrid.credentials WHERE owner_id = ?",
                String.class, ownerId);
        assertThat(encrypted).isNotBlank().doesNotContain(SECRET);

        mockMvc.perform(get("/api/integrations").header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(integrationId.toString()))
                .andExpect(jsonPath("$.data[0].hasSecret").value(true));

        mockMvc.perform(get("/api/integrations/{id}", integrationId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Company SMTP"));
    }

    @Test
    void createDuplicateName_returns409() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        mockMvc.perform(post("/api/integrations")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(smtpBody("Company SMTP", SECRET))))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/integrations")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(smtpBody("company smtp", SECRET))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INTEGRATION_NAME_TAKEN"));
    }

    @Test
    void createWithoutRequiredSecret_returns400() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);

        mockMvc.perform(post("/api/integrations")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(smtpBody("No Secret SMTP", null))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    void updateKeepingSecretWhenOmitted_andRotatingSecretWorks() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        MvcResult created = mockMvc.perform(post("/api/integrations")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(smtpBody("Company SMTP", SECRET))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID integrationId = UUID.fromString(parse(created).path("data").path("id").asText());
        String firstEncrypted = encryptedSecret(ownerId);

        // Update without a secret keeps the stored credential.
        Map<String, Object> update = smtpBody("Renamed SMTP", null);
        mockMvc.perform(put("/api/integrations/{id}", integrationId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Renamed SMTP"))
                .andExpect(jsonPath("$.data.hasSecret").value(true));
        assertThat(encryptedSecret(ownerId)).isEqualTo(firstEncrypted);

        // Update with a new secret re-encrypts it.
        mockMvc.perform(put("/api/integrations/{id}", integrationId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(smtpBody("Renamed SMTP", "rotated-secret-456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasSecret").value(true));
        String rotated = encryptedSecret(ownerId);
        assertThat(rotated).isNotEqualTo(firstEncrypted).doesNotContain("rotated-secret-456");
    }

    @Test
    void delete_removesIntegrationAndCredential() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        MvcResult created = mockMvc.perform(post("/api/integrations")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(smtpBody("Company SMTP", SECRET))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID integrationId = UUID.fromString(parse(created).path("data").path("id").asText());

        mockMvc.perform(delete("/api/integrations/{id}", integrationId).header(AUTH, auth))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/integrations/{id}", integrationId).header(AUTH, auth))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("INTEGRATION_NOT_FOUND"));

        Integer credentials = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.credentials WHERE owner_id = ?",
                Integer.class, ownerId);
        assertThat(credentials).isZero();
    }

    @Test
    void crossOwnerAccess_returns404() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        UUID otherId = insertUser("other@example.com");
        String otherAuth = bearer(otherId);

        MvcResult created = mockMvc.perform(post("/api/integrations")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(smtpBody("Company SMTP", SECRET))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID integrationId = UUID.fromString(parse(created).path("data").path("id").asText());

        mockMvc.perform(get("/api/integrations/{id}", integrationId).header(AUTH, otherAuth))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("INTEGRATION_NOT_FOUND"));
        mockMvc.perform(delete("/api/integrations/{id}", integrationId).header(AUTH, otherAuth))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/integrations").header(AUTH, otherAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    private Map<String, Object> smtpBody(String name, String secret) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("host", "smtp.example.com");
        config.put("port", 587);
        config.put("startTls", true);
        config.put("username", "no-reply@example.com");
        config.put("fromAddress", "no-reply@example.com");
        config.put("fromName", "Trigrid");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("type", "SMTP");
        body.put("config", config);
        if (secret != null) {
            body.put("secret", secret);
        }
        return body;
    }

    private String encryptedSecret(UUID ownerId) {
        return jdbcTemplate.queryForObject(
                "SELECT secret_encrypted FROM trigrid.credentials WHERE owner_id = ?",
                String.class, ownerId);
    }

    private UUID insertUser(String email) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                userId, email, "test-only-hash", "Test User");
        return userId;
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwtService.issueAccessToken(userId, "USER");
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private JsonNode parse(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
