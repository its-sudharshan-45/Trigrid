package com.trigrid.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.config.TrigridProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Issues and verifies HS256 JWT access tokens.
 *
 * <p>Only a minimal claim set is embedded: {@code sub}, {@code role}, {@code iat},
 * {@code exp}, {@code jti}, and {@code iss}. Email, password data, and profile fields
 * are never placed in the token.</p>
 */
@Service
public class JwtService {

    public static final String ALGORITHM = "HS256";
    public static final String ROLE_CLAIM = "role";
    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey signingKey;
    private final String issuer;
    private final Duration accessTtl;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public JwtService(TrigridProperties properties, Clock clock, ObjectMapper objectMapper) {
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.signingKey = buildSigningKey(properties.jwt() == null ? null : properties.jwt().secret());
        this.issuer = resolveIssuer(properties.jwt());
        this.accessTtl = resolveAccessTtl(properties.jwt());
    }

    public String issueAccessToken(UUID userId, String role) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(accessTtl);
        return Jwts.builder()
                .subject(userId.toString())
                .claim(ROLE_CLAIM, role)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .id(UUID.randomUUID().toString())
                .issuer(issuer)
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    public long accessTokenTtlSeconds() {
        return accessTtl.toSeconds();
    }

    public ParsedJwt parseAccessToken(String token) {
        if (token == null || token.isBlank()) {
            throw invalidToken();
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
            throw invalidToken();
        }
        requireHs256Header(parts[0]);

        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(issuer)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            if (claims.getSubject() == null
                    || claims.getIssuedAt() == null
                    || claims.getExpiration() == null
                    || claims.getId() == null) {
                throw invalidToken();
            }
            String role = claims.get(ROLE_CLAIM, String.class);
            if (role == null || role.isBlank()) {
                throw invalidToken();
            }
            UUID userId = UUID.fromString(claims.getSubject());
            return new ParsedJwt(
                    userId,
                    role,
                    claims.getId(),
                    claims.getIssuedAt().toInstant(),
                    claims.getExpiration().toInstant());
        } catch (ExpiredJwtException ex) {
            throw new JwtValidationException(ErrorCode.TOKEN_EXPIRED, "Access token expired.");
        } catch (JwtException | IllegalArgumentException ex) {
            throw invalidToken();
        }
    }

    /**
     * Explicit header inspection rejects {@code alg=none} and any algorithm other than HS256
     * before signature parsing, avoiding algorithm-confusion issues.
     */
    private void requireHs256Header(String encodedHeader) {
        try {
            byte[] headerBytes = Base64.getUrlDecoder().decode(encodedHeader);
            JsonNode header = objectMapper.readTree(headerBytes);
            JsonNode alg = header.get("alg");
            if (alg == null || !alg.isTextual() || !ALGORITHM.equals(alg.asText())) {
                throw invalidToken();
            }
        } catch (IllegalArgumentException | IOException ex) {
            throw invalidToken();
        }
    }

    private JwtValidationException invalidToken() {
        return new JwtValidationException(ErrorCode.TOKEN_INVALID, "Access token is invalid.");
    }

    private static SecretKey buildSigningKey(String configuredSecret) {
        if (configuredSecret == null || configuredSecret.isBlank()) {
            throw new IllegalStateException(
                    "TRIGRID_JWT_SECRET must be set to a Base64-encoded secret of at least 256 bits.");
        }
        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(configuredSecret.trim());
        } catch (RuntimeException ex) {
            throw new IllegalStateException(
                    "TRIGRID_JWT_SECRET must be valid Base64 encoding of at least 256 bits.", ex);
        }
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "TRIGRID_JWT_SECRET must decode to at least 256 bits (32 bytes).");
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }

    private static String resolveIssuer(TrigridProperties.JwtProperties jwt) {
        if (jwt == null || jwt.issuer() == null || jwt.issuer().isBlank()) {
            throw new IllegalStateException("JWT issuer must be configured.");
        }
        return jwt.issuer();
    }

    private static Duration resolveAccessTtl(TrigridProperties.JwtProperties jwt) {
        if (jwt == null || jwt.accessTtlMinutes() <= 0) {
            throw new IllegalStateException("JWT access token TTL must be greater than zero.");
        }
        return Duration.ofMinutes(jwt.accessTtlMinutes());
    }

    public record ParsedJwt(
            UUID userId,
            String role,
            String jti,
            Instant issuedAt,
            Instant expiresAt) {}
}
