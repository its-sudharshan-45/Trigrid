package com.trigrid.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.user.UserService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;

class GoogleAuthServiceTest {

    private GoogleAuthService service(String configuredUrl, String anonKey, String dbUser) {
        Environment env = Mockito.mock(Environment.class);
        Mockito.when(env.getProperty("spring.datasource.username")).thenReturn(dbUser);
        return new GoogleAuthService(
                Mockito.mock(UserService.class),
                Mockito.mock(JwtService.class),
                Mockito.mock(PasswordEncoder.class),
                new ObjectMapper(),
                Clock.systemUTC(),
                env,
                configuredUrl,
                anonKey);
    }

    @Test
    void derivesSupabaseUrlFromPoolerUsername() {
        assertThat(GoogleAuthService.deriveSupabaseUrl("", "postgres.abcdefghijklmnopqrst"))
                .isEqualTo("https://abcdefghijklmnopqrst.supabase.co");
        assertThat(GoogleAuthService.deriveSupabaseUrl("https://custom.example.co/", "postgres.abcdefghijklmnopqrst"))
                .isEqualTo("https://custom.example.co");
        assertThat(GoogleAuthService.deriveSupabaseUrl(null, "trigrid")).isNull();
        assertThat(GoogleAuthService.deriveSupabaseUrl("", null)).isNull();
    }

    @Test
    void disabledWithoutAnonKey_enabledWithKey() {
        GoogleAuthService disabled = service("", "", "postgres.abcdefghijklmnopqrst");
        assertThat(disabled.isEnabled()).isFalse();
        assertThat(disabled.config().enabled()).isFalse();
        assertThat(disabled.config().supabaseUrl()).isNull();

        GoogleAuthService enabled = service("", "anon-key-value", "postgres.abcdefghijklmnopqrst");
        assertThat(enabled.isEnabled()).isTrue();
        assertThat(enabled.config().supabaseUrl()).isEqualTo("https://abcdefghijklmnopqrst.supabase.co");
    }

    @Test
    void unverifiedEmailClaimsAreRejected() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        assertThat(GoogleAuthService.isEmailVerified(mapper.readTree("""
                {"email":"a@b.co","identities":[{"identity_data":{"email_verified":false}}]}""")))
                .isFalse();
        assertThat(GoogleAuthService.isEmailVerified(mapper.readTree("""
                {"email":"a@b.co","email_verified":false}"""))).isFalse();
        assertThat(GoogleAuthService.isEmailVerified(mapper.readTree("""
                {"email":"a@b.co","email_confirmed_at":"2026-01-01T00:00:00Z"}"""))).isTrue();
        assertThat(GoogleAuthService.isEmailVerified(mapper.readTree("""
                {"email":"a@b.co","identities":[{"identity_data":{"email_verified":true}}]}""")))
                .isTrue();
        assertThat(GoogleAuthService.isEmailVerified(mapper.readTree("""
                {"email":"a@b.co"}"""))).isTrue();
    }
}
