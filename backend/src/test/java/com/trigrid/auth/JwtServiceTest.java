package com.trigrid.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.config.TrigridProperties;
import com.trigrid.config.TrigridProperties.AiProperties;
import com.trigrid.config.TrigridProperties.CorsProperties;
import com.trigrid.config.TrigridProperties.EncryptionProperties;
import com.trigrid.config.TrigridProperties.JwtProperties;
import com.trigrid.config.TrigridProperties.RateLimitProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String SECRET = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final String OTHER_SECRET = Base64.getEncoder()
            .encodeToString("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void issueAccessToken_embedsOnlyExpectedClaimsAndHs256Header() throws Exception {
        JwtService jwtService = new JwtService(properties(SECRET, 30, "trigrid"), CLOCK, MAPPER);
        UUID userId = UUID.randomUUID();

        String token = jwtService.issueAccessToken(userId, "USER");

        String[] parts = token.split("\\.");
        assertThat(parts).hasSize(3);
        JsonNode header = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[0]));
        JsonNode claims = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1]));

        assertThat(header.get("alg").asText()).isEqualTo("HS256");
        assertThat(claims.get("sub").asText()).isEqualTo(userId.toString());
        assertThat(claims.get("role").asText()).isEqualTo("USER");
        assertThat(claims.get("iss").asText()).isEqualTo("trigrid");
        assertThat(claims.get("iat").asLong()).isEqualTo(NOW.getEpochSecond());
        assertThat(claims.get("exp").asLong()).isEqualTo(NOW.plusSeconds(1800).getEpochSecond());
        assertThat(claims.get("jti").asText()).isNotBlank();
        assertThat(claims.has("email")).isFalse();
        assertThat(claims.has("password")).isFalse();
        assertThat(claims.has("fullName")).isFalse();

        JwtService.ParsedJwt parsed = jwtService.parseAccessToken(token);
        assertThat(parsed.userId()).isEqualTo(userId);
        assertThat(parsed.role()).isEqualTo("USER");
        assertThat(parsed.expiresAt()).isEqualTo(NOW.plusSeconds(1800));
        assertThat(parsed.jti()).isEqualTo(claims.get("jti").asText());
    }

    @Test
    void parseAccessToken_rejectsExpiredToken() {
        JwtService issuer = new JwtService(
                properties(SECRET, 30, "trigrid"),
                Clock.fixed(NOW.minus(Duration.ofMinutes(31)), ZoneOffset.UTC),
                MAPPER);
        String token = issuer.issueAccessToken(UUID.randomUUID(), "USER");
        JwtService verifier = new JwtService(properties(SECRET, 30, "trigrid"), CLOCK, MAPPER);

        assertThatThrownBy(() -> verifier.parseAccessToken(token))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).errorCode())
                .isEqualTo(ErrorCode.TOKEN_EXPIRED);
    }

    @Test
    void parseAccessToken_rejectsAlgNoneAndUnexpectedAlgorithms() {
        JwtService jwtService = new JwtService(properties(SECRET, 30, "trigrid"), CLOCK, MAPPER);
        UUID userId = UUID.randomUUID();

        String noneHeader = base64Url("{\"alg\":\"none\",\"typ\":\"JWT\"}");
        String payload = base64Url("{\"sub\":\"" + userId + "\",\"role\":\"USER\",\"iss\":\"trigrid\",\"iat\":"
                + NOW.getEpochSecond() + ",\"exp\":" + NOW.plusSeconds(1800).getEpochSecond()
                + ",\"jti\":\"" + UUID.randomUUID() + "\"}");
        String algNone = noneHeader + "." + payload + ".";
        String algNoneWithSignature = noneHeader + "." + payload + ".not-a-real-signature";

        assertThatThrownBy(() -> jwtService.parseAccessToken(algNone))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).errorCode())
                .isEqualTo(ErrorCode.TOKEN_INVALID);
        assertThatThrownBy(() -> jwtService.parseAccessToken(algNoneWithSignature))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).errorCode())
                .isEqualTo(ErrorCode.TOKEN_INVALID);

        String longSecret = Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        String hs384Token = Jwts.builder()
                .subject(userId.toString())
                .claim("role", "USER")
                .issuer("trigrid")
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(NOW.plusSeconds(1800)))
                .id(UUID.randomUUID().toString())
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(longSecret)), Jwts.SIG.HS384)
                .compact();

        assertThatThrownBy(() -> jwtService.parseAccessToken(hs384Token))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).errorCode())
                .isEqualTo(ErrorCode.TOKEN_INVALID);
    }

    @Test
    void parseAccessToken_rejectsWrongSignatureWrongIssuerAndMalformedTokens() {
        JwtService verifier = new JwtService(properties(SECRET, 30, "trigrid"), CLOCK, MAPPER);
        JwtService other = new JwtService(properties(OTHER_SECRET, 30, "trigrid"), CLOCK, MAPPER);
        JwtService wrongIssuerService = new JwtService(properties(SECRET, 30, "other-issuer"), CLOCK, MAPPER);
        UUID userId = UUID.randomUUID();

        String wrongSignature = other.issueAccessToken(userId, "USER");
        String wrongIssuer = wrongIssuerService.issueAccessToken(userId, "USER");

        for (String token : List.of(wrongSignature, wrongIssuer, "not-a-jwt", "a.b.c", "a.b", "")) {
            assertThatThrownBy(() -> verifier.parseAccessToken(token))
                    .isInstanceOf(JwtValidationException.class)
                    .extracting(ex -> ((JwtValidationException) ex).errorCode())
                    .isEqualTo(ErrorCode.TOKEN_INVALID);
        }
        assertThatThrownBy(() -> verifier.parseAccessToken(null))
                .isInstanceOf(JwtValidationException.class);
    }

    @Test
    void constructor_failsFast_whenSecretMissingOrTooShort() {
        assertThatThrownBy(() -> new JwtService(properties("", 30, "trigrid"), CLOCK, MAPPER))
                .isInstanceOf(IllegalStateException.class);

        String shortSecret = Base64.getEncoder()
                .encodeToString("too-short-secret".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> new JwtService(properties(shortSecret, 30, "trigrid"), CLOCK, MAPPER))
                .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> new JwtService(properties("!!!not-base64!!!", 30, "trigrid"), CLOCK, MAPPER))
                .isInstanceOf(IllegalStateException.class);
    }

    private static String base64Url(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static TrigridProperties properties(String secret, long ttlMinutes, String issuer) {
        return new TrigridProperties(
                "inprocess",
                "http://localhost:8080",
                new CorsProperties(List.of("http://localhost:5173")),
                new JwtProperties(secret, ttlMinutes, issuer),
                new EncryptionProperties("", 1, null),
                new RateLimitProperties(true),
                new AiProperties("", "", null, null, null, null));
    }
}
