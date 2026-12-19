package com.trigrid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.config.TrigridProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * End-to-end HTTP contract tests for Phase 1 authentication and user APIs.
 * Runs against the real Spring Security filter chain, controllers, services, repositories,
 * and PostgreSQL schema created by Flyway.
 */
class AuthApiIT extends IntegrationTestBase {

    private static final String PASSWORD = "S3cure-Passw0rd!";
    private static final String EMAIL = "asha@example.com";
    private static final String FULL_NAME = "Asha Kumar";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TrigridProperties properties;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("TRUNCATE TABLE trigrid.password_reset_tokens, trigrid.users CASCADE");
    }

    @Test
    void register_success_normalizesEmail_hashesPassword_andReturnsSafePayload() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "  Asha@Example.COM  ",
                                "password", PASSWORD,
                                "fullName", "  Asha Kumar  "))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.email").value(EMAIL))
                .andExpect(jsonPath("$.data.fullName").value(FULL_NAME))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andReturn();

        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = objectMapper.readTree(body).path("data");
        UUID userId = UUID.fromString(data.path("id").asText());
        assertThat(data.path("createdAt").asText()).isNotBlank();
        assertThat(body).doesNotContain(PASSWORD);
        assertThat(body).doesNotContain("passwordHash");
        assertThat(body).doesNotContain("password");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT email, password_hash, full_name, role, enabled FROM trigrid.users WHERE id = ?",
                userId);
        assertThat(row.get("email")).isEqualTo(EMAIL);
        assertThat(row.get("full_name")).isEqualTo(FULL_NAME);
        assertThat(row.get("role")).isEqualTo("USER");
        assertThat(row.get("enabled")).isEqualTo(true);

        String storedHash = (String) row.get("password_hash");
        assertThat(storedHash).startsWith("$2a$12$").isNotEqualTo(PASSWORD);
        assertThat(storedHash).doesNotContain(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, storedHash)).isTrue();
    }

    @Test
    void register_duplicateEmail_isCaseInsensitiveAndReturns409() throws Exception {
        register(EMAIL, PASSWORD, FULL_NAME);

        MvcResult duplicate = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "  ASHA@EXAMPLE.COM ",
                                "password", "An0ther-Secure-Pass!",
                                "fullName", "Someone Else"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("EMAIL_ALREADY_REGISTERED"))
                .andExpect(jsonPath("$.error.traceId").isNotEmpty())
                .andReturn();

        assertThat(duplicate.getResponse().getContentAsString())
                .doesNotContain("Another-Secure")
                .doesNotContain("Exception");
        assertThat(countUsers()).isEqualTo(1);
    }

    @Test
    void register_invalidInputs_returnValidationDetailsAndNoInternals() throws Exception {
        MvcResult invalid = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "not-an-email",
                                "password", "short",
                                "fullName", "A"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andReturn();

        JsonNode error = parse(invalid).path("error");
        List<String> fields = fieldNames(error.path("details"));
        assertThat(fields).contains("email", "fullName", "password");
        assertThat(error.path("traceId").asText()).isNotBlank();
        assertThat(error.path("message").asText()).isEqualTo("Request validation failed.");
        assertThat(invalid.getResponse().getContentAsString())
                .doesNotContain("org.springframework")
                .doesNotContain("Exception");

        // Password must not equal the email even when all other policy rules pass.
        MvcResult equalsEmail = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "asha1@example.com",
                                "password", "Asha1@Example.com",
                                "fullName", "Asha Kumar"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andReturn();
        JsonNode details = parse(equalsEmail).path("error").path("details");
        List<String> messages = new ArrayList<>();
        details.forEach(detail -> messages.add(detail.path("field").asText() + ":" + detail.path("message").asText()));
        assertThat(messages).containsExactly("password:must not be equal to the email");
        assertThat(countUsers()).isZero();

        // Bean-validation-only failures (blank fields) use the same envelope.
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", " ", "password", " ", "fullName", ""))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.details").isArray());
    }

    @Test
    void malformedJson_returns400EnvelopeWithoutInternals() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"asha@example.com\",\"password\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("MALFORMED_JSON"))
                .andExpect(jsonPath("$.error.traceId").isNotEmpty())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain("Exception")
                .doesNotContain("JsonParseException")
                .doesNotContain("com.fasterxml");
    }

    @Test
    void login_success_issuesMinimalJwt_updatesLastLogin_andProfileEndpointsWork() throws Exception {
        UUID userId = register(EMAIL, PASSWORD, FULL_NAME);

        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "  ASHA@example.com ", "password", PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(1800))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.user.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.user.email").value(EMAIL))
                .andExpect(jsonPath("$.data.user.fullName").value(FULL_NAME))
                .andExpect(jsonPath("$.data.user.role").value("USER"))
                .andReturn();

        String loginBody = login.getResponse().getContentAsString();
        assertThat(loginBody).doesNotContain("passwordHash").doesNotContain(PASSWORD);

        String token = parse(login).path("data").path("accessToken").asText();
        JsonNode header = decodeJwtPart(token, 0);
        JsonNode claims = decodeJwtPart(token, 1);

        assertThat(header.path("alg").asText()).isEqualTo("HS256");
        List<String> claimNames = new ArrayList<>();
        claims.fieldNames().forEachRemaining(claimNames::add);
        assertThat(claimNames).containsExactlyInAnyOrder("iss", "sub", "role", "iat", "exp", "jti");
        assertThat(claims.path("iss").asText()).isEqualTo("trigrid");
        assertThat(claims.path("sub").asText()).isEqualTo(userId.toString());
        assertThat(claims.path("role").asText()).isEqualTo("USER");
        assertThat(claims.path("jti").asText()).isNotBlank();
        assertThat(UUID.fromString(claims.path("jti").asText())).isNotNull();
        long iat = claims.path("iat").asLong();
        long exp = claims.path("exp").asLong();
        assertThat(exp - iat).isEqualTo(30 * 60L);
        assertThat(Math.abs(iat - Instant.now().getEpochSecond())).isLessThan(30);
        assertThat(claims.has("email")).isFalse();
        assertThat(claims.has("fullName")).isFalse();
        assertThat(claims.has("password")).isFalse();

        Timestamp lastLogin = jdbcTemplate.queryForObject(
                "SELECT last_login_at FROM trigrid.users WHERE id = ?", Timestamp.class, userId);
        assertThat(lastLogin).isNotNull();
        assertThat(lastLogin.toInstant()).isAfter(Instant.now().minusSeconds(30));

        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.email").value(EMAIL))
                .andExpect(jsonPath("$.data.fullName").value(FULL_NAME))
                .andExpect(jsonPath("$.data.role").value("USER"));

        MvcResult usersMe = mockMvc.perform(
                        get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.email").value(EMAIL))
                .andExpect(jsonPath("$.data.fullName").value(FULL_NAME))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andReturn();
        assertThat(usersMe.getResponse().getContentAsString())
                .doesNotContain("passwordHash")
                .doesNotContain("password");
    }

    @Test
    void login_failures_useOneGenericError_forWrongPasswordUnknownEmailAndDisabledAccount() throws Exception {
        UUID userId = register(EMAIL, PASSWORD, FULL_NAME);

        MvcResult wrongPassword = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", EMAIL, "password", "Wr0ng-Password!"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        MvcResult unknownEmail = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "nobody@example.com", "password", PASSWORD))))
                .andExpect(status().isUnauthorized())
                .andReturn();

        jdbcTemplate.update("UPDATE trigrid.users SET enabled = false WHERE id = ?", userId);
        MvcResult disabled = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", EMAIL, "password", PASSWORD))))
                .andExpect(status().isUnauthorized())
                .andReturn();

        for (MvcResult result : List.of(wrongPassword, unknownEmail, disabled)) {
            JsonNode error = parse(result).path("error");
            assertThat(error.path("code").asText()).isEqualTo("INVALID_CREDENTIALS");
            assertThat(error.path("message").asText()).isEqualTo("Invalid email or password.");
            assertThat(error.path("traceId").asText()).isNotBlank();
            assertThat(result.getResponse().getContentAsString())
                    .doesNotContain(EMAIL, "nobody@example.com", PASSWORD);
        }
        assertThat(disabled.getResponse().getContentAsString())
                .doesNotContain("disabled")
                .doesNotContain("locked");
    }

    @Test
    void protectedEndpoints_rejectMissingMalformedExpiredInvalidAndUnknownTokensWith401() throws Exception {
        UUID userId = register(EMAIL, PASSWORD, FULL_NAME);
        String validToken = loginAndGetToken(EMAIL, PASSWORD);
        SecretKey validKey = testSigningKey();

        // Missing Authorization header.
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("TOKEN_INVALID"));

        // Every user endpoint is protected.
        mockMvc.perform(put("/api/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("fullName", "New Name"))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/users/me/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", PASSWORD, "newPassword", "N3w-Secure-Passw0rd!"))))
                .andExpect(status().isUnauthorized());

        // Malformed headers and tokens.
        for (String header : List.of("Bearer", "Bearer ", "Bearer not-a-jwt", "Bearer a.b.c", "Basic abc")) {
            mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, header))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("TOKEN_INVALID"));
        }

        // Tampered signature: alter a signature character in the middle of the segment.
        String[] tokenParts = validToken.split("\\.");
        char[] signature = tokenParts[2].toCharArray();
        int index = signature.length / 2;
        signature[index] = signature[index] == 'A' ? 'B' : 'A';
        String tampered = tokenParts[0] + "." + tokenParts[1] + "." + new String(signature);
        assertUnauthorizedToken(tampered, "TOKEN_INVALID");

        Instant now = Instant.now();
        // Expired but otherwise valid token.
        String expired = Jwts.builder()
                .subject(userId.toString())
                .claim("role", "USER")
                .issuer("trigrid")
                .issuedAt(Date.from(now.minusSeconds(3600)))
                .expiration(Date.from(now.minusSeconds(60)))
                .id(UUID.randomUUID().toString())
                .signWith(validKey, Jwts.SIG.HS256)
                .compact();
        assertUnauthorizedToken(expired, "TOKEN_EXPIRED");

        // Wrong signing key.
        SecretKey otherKey = Keys.hmacShaKeyFor(
                "other-test-key-that-is-32-bytes!!".getBytes(StandardCharsets.UTF_8));
        String wrongSignature = Jwts.builder()
                .subject(userId.toString())
                .claim("role", "USER")
                .issuer("trigrid")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(1800)))
                .id(UUID.randomUUID().toString())
                .signWith(otherKey, Jwts.SIG.HS256)
                .compact();
        assertUnauthorizedToken(wrongSignature, "TOKEN_INVALID");

        // Wrong issuer.
        String wrongIssuer = Jwts.builder()
                .subject(userId.toString())
                .claim("role", "USER")
                .issuer("another-service")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(1800)))
                .id(UUID.randomUUID().toString())
                .signWith(validKey, Jwts.SIG.HS256)
                .compact();
        assertUnauthorizedToken(wrongIssuer, "TOKEN_INVALID");

        // Missing required claims.
        String missingRole = Jwts.builder()
                .subject(userId.toString())
                .issuer("trigrid")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(1800)))
                .id(UUID.randomUUID().toString())
                .signWith(validKey, Jwts.SIG.HS256)
                .compact();
        assertUnauthorizedToken(missingRole, "TOKEN_INVALID");

        // alg=none and an unexpected algorithm must both be rejected.
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString((
                "{\"sub\":\"" + userId + "\",\"role\":\"USER\",\"iss\":\"trigrid\",\"iat\":"
                        + now.getEpochSecond() + ",\"exp\":" + now.plusSeconds(1800).getEpochSecond()
                        + ",\"jti\":\"" + UUID.randomUUID() + "\"}").getBytes(StandardCharsets.UTF_8));
        String algNone = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
                + "." + payload + ".not-empty";
        assertUnauthorizedToken(algNone, "TOKEN_INVALID");

        SecretKey longKey = Keys.hmacShaKeyFor(
                "a-48-byte-key-for-hs384-signing-tests-0123456789".getBytes(StandardCharsets.UTF_8));
        String hs384 = Jwts.builder()
                .subject(userId.toString())
                .claim("role", "USER")
                .issuer("trigrid")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(1800)))
                .id(UUID.randomUUID().toString())
                .signWith(longKey, Jwts.SIG.HS384)
                .compact();
        assertUnauthorizedToken(hs384, "TOKEN_INVALID");

        // A correctly signed token for a user that no longer exists.
        String unknownUser = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .claim("role", "USER")
                .issuer("trigrid")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(1800)))
                .id(UUID.randomUUID().toString())
                .signWith(validKey, Jwts.SIG.HS256)
                .compact();
        assertUnauthorizedToken(unknownUser, "TOKEN_INVALID");

        // A token for an account disabled after issuance must stop working immediately.
        jdbcTemplate.update("UPDATE trigrid.users SET enabled = false WHERE id = ?", userId);
        assertUnauthorizedToken(validToken, "TOKEN_INVALID");
    }

    @Test
    void unknownRoutesAndWrongMethodsReturnStandardErrorEnvelopes() throws Exception {
        mockMvc.perform(get("/api/does-not-exist"))
                .andExpect(status().isUnauthorized());

        MvcResult notFound = mockMvc.perform(get("/api/does-not-exist")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + loginAndGetTokenForNewUser()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.error.traceId").isNotEmpty())
                .andReturn();
        assertThat(notFound.getResponse().getContentAsString()).doesNotContain("Exception");

        String token = loginAndGetToken("errors@example.com", PASSWORD);
        MvcResult wrongMethod = mockMvc.perform(post("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.error.traceId").isNotEmpty())
                .andReturn();
        assertThat(wrongMethod.getResponse().getContentAsString()).doesNotContain("Exception");

        MvcResult wrongMediaType = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("email=asha@example.com"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"))
                .andReturn();
        assertThat(wrongMediaType.getResponse().getContentAsString()).doesNotContain("Exception");
    }

    @Test
    void requestId_isPropagatedOrReplaced_andMatchesErrorTraceId() throws Exception {
        mockMvc.perform(get("/api/auth/me").header("X-Request-Id", "client-trace_123"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Request-Id", "client-trace_123"))
                .andExpect(jsonPath("$.error.traceId").value("client-trace_123"));

        MvcResult unsafe = mockMvc.perform(get("/api/auth/me").header("X-Request-Id", "bad trace id!"))
                .andExpect(status().isUnauthorized())
                .andReturn();
        String responseTrace = unsafe.getResponse().getHeader("X-Request-Id");
        assertThat(responseTrace).isNotBlank().isNotEqualTo("bad trace id!");
        assertThat(parse(unsafe).path("error").path("traceId").asText()).isEqualTo(responseTrace);
    }

    @Test
    void profileUpdate_usesAuthenticatedPrincipal_ignoresClientIdentityFields_andValidates() throws Exception {
        UUID userId = register(EMAIL, PASSWORD, FULL_NAME);
        String token = loginAndGetToken(EMAIL, PASSWORD);
        UUID otherId = UUID.randomUUID();

        mockMvc.perform(put("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "fullName", "  Asha Updated  ",
                                "id", otherId.toString(),
                                "email", "attacker@example.com",
                                "role", "ADMIN",
                                "enabled", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.email").value(EMAIL))
                .andExpect(jsonPath("$.data.fullName").value("Asha Updated"))
                .andExpect(jsonPath("$.data.role").value("USER"));

        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName").value("Asha Updated"));

        mockMvc.perform(put("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("fullName", " A "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.details[0].field").value("fullName"));

        mockMvc.perform(put("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("fullName", " "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT email, full_name, role, enabled FROM trigrid.users WHERE id = ?", userId);
        assertThat(row.get("email")).isEqualTo(EMAIL);
        assertThat(row.get("full_name")).isEqualTo("Asha Updated");
        assertThat(row.get("role")).isEqualTo("USER");
        assertThat(row.get("enabled")).isEqualTo(true);
        assertThat(countUsers()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.users WHERE id = ?", Integer.class, otherId)).isZero();
    }

    @Test
    void changePassword_requiresCurrentPassword_enforcesPolicy_andSwitchesLoginPassword() throws Exception {
        String email = "asha1@example.com";
        UUID userId = register(email, PASSWORD, FULL_NAME);
        String token = loginAndGetToken(email, PASSWORD);
        String originalHash = passwordHash(userId);

        // Wrong current password is reported specifically and changes nothing.
        mockMvc.perform(put("/api/users/me/password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "currentPassword", "Wr0ng-Current-Pass1",
                                "newPassword", "N3w-Secure-Passw0rd!"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("CURRENT_PASSWORD_INCORRECT"));
        assertThat(passwordHash(userId)).isEqualTo(originalHash);

        // The new password must satisfy the same policy as registration.
        mockMvc.perform(put("/api/users/me/password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", PASSWORD, "newPassword", "short1"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.details[0].field").value("newPassword"));

        mockMvc.perform(put("/api/users/me/password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", PASSWORD, "newPassword", email))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.details[0].message").value("must not be equal to the email"));
        assertThat(passwordHash(userId)).isEqualTo(originalHash);

        String newPassword = "N3w-Secure-Passw0rd!";
        mockMvc.perform(put("/api/users/me/password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", PASSWORD, "newPassword", newPassword))))
                .andExpect(status().isNoContent());

        String newHash = passwordHash(userId);
        assertThat(newHash).isNotEqualTo(originalHash);
        assertThat(newHash).startsWith("$2a$12$");
        assertThat(passwordEncoder.matches(newPassword, newHash)).isTrue();
        assertThat(passwordEncoder.matches(PASSWORD, newHash)).isFalse();

        // Old password no longer works; new password works.
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", newPassword))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty());
    }

    @Test
    void cors_allowsOnlyConfiguredOrigins() throws Exception {
        mockMvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type,authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));

        mockMvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    private void assertUnauthorizedToken(String token, String expectedCode) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        JsonNode error = parse(result).path("error");
        assertThat(error.path("code").asText()).isEqualTo(expectedCode);
        assertThat(error.path("message").asText()).isNotBlank();
        assertThat(error.path("traceId").asText()).isNotBlank();
        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain("Exception")
                .doesNotContain("io.jsonwebtoken")
                .doesNotContain("stack");
    }

    private UUID register(String email, String password, String fullName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password, "fullName", fullName))))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(parse(result).path("data").path("id").asText());
    }

    private String loginAndGetTokenForNewUser() throws Exception {
        register("errors@example.com", PASSWORD, FULL_NAME);
        return loginAndGetToken("errors@example.com", PASSWORD);
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        ResultActions actions = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password))))
                .andExpect(status().isOk());
        return parse(actions.andReturn()).path("data").path("accessToken").asText();
    }

    private long countUsers() {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM trigrid.users", Long.class);
        return count == null ? 0 : count;
    }

    private String passwordHash(UUID userId) {
        return jdbcTemplate.queryForObject(
                "SELECT password_hash FROM trigrid.users WHERE id = ?", String.class, userId);
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private JsonNode parse(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private List<String> fieldNames(JsonNode details) {
        List<String> fields = new ArrayList<>();
        for (Iterator<JsonNode> it = details.elements(); it.hasNext(); ) {
            fields.add(it.next().path("field").asText());
        }
        return fields;
    }

    private JsonNode decodeJwtPart(String token, int index) throws Exception {
        String part = token.split("\\.")[index];
        return objectMapper.readTree(Base64.getUrlDecoder().decode(part));
    }

    private SecretKey testSigningKey() {
        return Keys.hmacShaKeyFor(Decoders.BASE64.decode(properties.jwt().secret()));
    }
}
