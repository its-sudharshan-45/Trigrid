package com.trigrid.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.auth.dto.AuthUserResponse;
import com.trigrid.auth.dto.GoogleConfigResponse;
import com.trigrid.auth.dto.LoginResponse;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.user.UserAuthView;
import com.trigrid.user.UserProfile;
import com.trigrid.user.UserService;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * "Continue with Google" via Supabase Auth, without the Supabase SDK.
 *
 * <p>The browser starts Supabase OAuth (redirect to
 * {@code <supabaseUrl>/auth/v1/authorize?provider=google}) and returns with a
 * Supabase access token in the URL fragment. This service validates that token
 * server-side against {@code GET /auth/v1/user} (anon key + bearer token),
 * find-or-creates the local Trigrid user by email, and issues a normal Trigrid
 * JWT — so email/password login and all existing authorization are unchanged.
 * Disabled (button hidden) unless {@code SUPABASE_ANON_KEY} is configured.
 * The Supabase URL is taken from {@code SUPABASE_URL} or derived from the
 * Supabase pooler DB username ({@code postgres.<project-ref>}).</p>
 */
@Slf4j
@Service
public class GoogleAuthService {

    private final UserService userService;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final String supabaseUrl;
    private final String anonKey;
    private final RestClient restClient;

    public GoogleAuthService(
            UserService userService,
            JwtService jwtService,
            PasswordEncoder passwordEncoder,
            ObjectMapper objectMapper,
            Clock clock,
            Environment environment,
            @Value("${trigrid.supabase.url:}") String configuredUrl,
            @Value("${trigrid.supabase.anon-key:}") String anonKey) {
        this.userService = userService;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.supabaseUrl = deriveSupabaseUrl(configuredUrl, environment.getProperty("spring.datasource.username"));
        this.anonKey = anonKey == null ? "" : anonKey.trim();
        this.restClient = isEnabled() ? RestClient.builder()
                .baseUrl(this.supabaseUrl)
                .requestFactory(googleAuthRequestFactory())
                .build() : null;
    }

    static String deriveSupabaseUrl(String configuredUrl, String datasourceUsername) {
        if (configuredUrl != null && !configuredUrl.isBlank()) {
            String url = configuredUrl.trim();
            while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
            return url;
        }
        if (datasourceUsername != null && datasourceUsername.contains(".")) {
            String ref = datasourceUsername.substring(datasourceUsername.indexOf('.') + 1).trim();
            if (!ref.isEmpty()) {
                return "https://" + ref + ".supabase.co";
            }
        }
        return null;
    }

    public boolean isEnabled() {
        return supabaseUrl != null && !anonKey.isBlank();
    }

    public GoogleConfigResponse config() {
        return new GoogleConfigResponse(isEnabled(), isEnabled() ? supabaseUrl : null);
    }

    public LoginResponse loginWithGoogle(String accessToken) {
        if (!isEnabled() || accessToken == null || accessToken.isBlank()) {
            throw new TrigridException(ErrorCode.INVALID_CREDENTIALS);
        }
        JsonNode supabaseUser = fetchSupabaseUser(accessToken.trim());
        String email = supabaseUser.path("email").asText("").trim().toLowerCase(Locale.ROOT);
        if (email.isEmpty() || !email.contains("@")) {
            throw new TrigridException(ErrorCode.INVALID_CREDENTIALS);
        }
        // Never link a pre-existing local account to an identity whose email is
        // positively unverified: whoever controls that Supabase session could
        // otherwise sign in as the victim's password account.
        if (!isEmailVerified(supabaseUser)) {
            log.warn("Google login rejected: unverified email claim");
            throw new TrigridException(ErrorCode.INVALID_CREDENTIALS);
        }
        String fullName = displayName(supabaseUser, email);

        Optional<UserAuthView> existing = userService.findAuthByEmail(email);
        UserAuthView account;
        if (existing.isPresent()) {
            account = existing.get();
            if (!account.enabled()) {
                throw new TrigridException(ErrorCode.INVALID_CREDENTIALS);
            }
        } else {
            account = createGoogleUser(email, fullName);
        }

        userService.recordSuccessfulLogin(account.id(), clock.instant());
        String token = jwtService.issueAccessToken(account.id(), account.role());
        log.info("Google login succeeded userId={}", account.id());
        return new LoginResponse(
                token, "Bearer", jwtService.accessTokenTtlSeconds(), AuthUserResponse.from(account));
    }

    private UserAuthView createGoogleUser(String email, String fullName) {
        try {
            // Random unusable password: Google accounts authenticate only via Google.
            String randomPassword = UUID.randomUUID().toString();
            UserProfile created = userService.createUser(email, passwordEncoder.encode(randomPassword), fullName);
            return userService.findAuthByEmail(email)
                    .orElse(new UserAuthView(created.id(), created.email(), created.fullName(), "", created.role(), true));
        } catch (DataIntegrityViolationException ex) {
            // Concurrent first Google login for the same email: use the winning row.
            return userService.findAuthByEmail(email)
                    .orElseThrow(() -> new TrigridException(ErrorCode.INVALID_CREDENTIALS));
        }
    }

    private JsonNode fetchSupabaseUser(String accessToken) {
        String body;
        try {
            body = restClient.get()
                    .uri("/auth/v1/user")
                    .header("apikey", anonKey)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException ex) {
            log.warn("Google token validation failed errorType={}", ex.getClass().getSimpleName());
            throw new TrigridException(ErrorCode.INVALID_CREDENTIALS);
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            if (node == null || node.isNull()) {
                throw new TrigridException(ErrorCode.INVALID_CREDENTIALS);
            }
            return node;
        } catch (TrigridException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new TrigridException(ErrorCode.INVALID_CREDENTIALS);
        }
    }

    private static String displayName(JsonNode supabaseUser, String email) {
        JsonNode meta = supabaseUser.path("user_metadata");
        String name = text(meta, "full_name");
        if (name.isBlank()) name = text(meta, "name");
        if (name.isBlank()) {
            String given = text(meta, "given_name");
            String family = text(meta, "family_name");
            if (!given.isBlank() || !family.isBlank()) name = (given + " " + family).trim();
        }
        if (name.isBlank()) {
            name = email.substring(0, email.indexOf('@'));
        }
        name = name.trim();
        return name.length() < 2 ? "Trigrid User" : (name.length() > 120 ? name.substring(0, 120) : name);
    }

    /**
     * Conservative verification check against the Supabase GoTrue user object.
     * Returns false only on positive evidence the email is unverified: an
     * explicit {@code email_verified=false} (top-level or in an identity's
     * {@code identity_data}). Payloads carrying no verification fields at all keep
     * the previous behavior (Google OAuth identities are verified by the
     * provider), so legitimate Google sign-ins are unaffected.
     */
    static boolean isEmailVerified(JsonNode supabaseUser) {
        JsonNode confirmedAt = supabaseUser.path("email_confirmed_at");
        if (confirmedAt.isTextual() && !confirmedAt.asText().isBlank()) {
            return true;
        }
        JsonNode topLevel = supabaseUser.path("email_verified");
        if (topLevel.isBoolean()) {
            return topLevel.asBoolean();
        }
        JsonNode identities = supabaseUser.path("identities");
        boolean sawUnverified = false;
        if (identities.isArray()) {
            for (JsonNode identity : identities) {
                JsonNode verified = identity.path("identity_data").path("email_verified");
                if (verified.isBoolean() && verified.asBoolean()) {
                    return true;
                }
                if (verified.isBoolean()) {
                    sawUnverified = true;
                }
            }
        }
        // Identities exist but none positively verified the email.
        return !sawUnverified;
    }

    private static SimpleClientHttpRequestFactory googleAuthRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3_000);
        factory.setReadTimeout(5_000);
        return factory;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : "";
    }
}
