package com.trigrid.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.config.TrigridProperties;
import com.trigrid.integration.CredentialEncryptionService;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class Phase8OAuthComponentTest {

    private static final String KEY_B64 =
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");

    private CredentialEncryptionService encryption() {
        return new CredentialEncryptionService(new TrigridProperties(null, null, null, null,
                new TrigridProperties.EncryptionProperties(KEY_B64, 1, null), null, null), new SecureRandom());
    }

    private ConnectedAccount account(UUID owner, CredentialEncryptionService enc, Instant expiresAt, boolean withRefresh) {
        ConnectedAccount a = new ConnectedAccount(owner, OAuthProvider.GOOGLE, "google-sub-1", "");
        ReflectionTestUtils.setField(a, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(a, "version", 0L);
        a.applyTokens(enc.encryptWithAad(a.accessAad(), "access-old"),
                withRefresh ? enc.encryptWithAad(a.refreshAad(), "refresh-old") : null,
                "Bearer", "scope1", expiresAt, NOW);
        return a;
    }

    @Test
    void pkceMatchesRfc7636VectorAndRejectsTamper() {
        assertThat(PkceSupport.challengeS256(PkceSupport.RFC7636_VERIFIER))
                .isEqualTo(PkceSupport.RFC7636_CHALLENGE);
        assertThat(PkceSupport.verify(PkceSupport.RFC7636_VERIFIER, PkceSupport.RFC7636_CHALLENGE)).isTrue();
        assertThat(PkceSupport.verify("wrong-verifierxxxxxxxxxxxxxxxxxxxxxxxxxx", PkceSupport.RFC7636_CHALLENGE))
                .isFalse();
        String generated = PkceSupport.generateVerifier(new SecureRandom());
        assertThat(generated).hasSize(43);
        assertThat(PkceSupport.challengeS256(generated)).hasSize(43).doesNotContain("=");
    }

    @Test
    void validTokenReturnedWithoutRefreshAndEncryptedAtRest() {
        CredentialEncryptionService enc = encryption();
        UUID owner = UUID.randomUUID();
        ConnectedAccount a = account(owner, enc, NOW.plusSeconds(3600), true);
        assertThat(a.getAccessTokenEncrypted()).doesNotContain("access-old");
        ConnectedAccountRepository repo = mock(ConnectedAccountRepository.class);
        when(repo.findByIdAndOwnerId(a.getId(), owner)).thenReturn(Optional.of(a));
        OAuthTokenService svc = new OAuthTokenService(repo, mock(OAuthProviderClient.class), enc,
                Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(svc.getValidAccessToken(owner, a.getId(), OAuthProvider.GOOGLE)).isEqualTo("access-old");
    }

    @Test
    void expiredTokenRefreshesAndRotatesRefreshToken() {
        CredentialEncryptionService enc = encryption();
        UUID owner = UUID.randomUUID();
        ConnectedAccount a = account(owner, enc, NOW.minusSeconds(10), true);
        ConnectedAccountRepository repo = mock(ConnectedAccountRepository.class);
        when(repo.findByIdAndOwnerId(a.getId(), owner)).thenReturn(Optional.of(a));
        when(repo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        OAuthProviderClient client = mock(OAuthProviderClient.class);
        when(client.refresh(eq(OAuthProvider.GOOGLE), eq("refresh-old")))
                .thenReturn(new OAuthProviderClient.TokenResponse("access-new", "refresh-new", 3600L, "Bearer", "scope1"));
        OAuthTokenService svc = new OAuthTokenService(repo, client, enc, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(svc.getValidAccessToken(owner, a.getId(), OAuthProvider.GOOGLE)).isEqualTo("access-new");
        assertThat(enc.decryptWithAad(a.refreshAad(), a.getRefreshTokenEncrypted())).isEqualTo("refresh-new");
        assertThat(a.getLastRefreshedAt()).isEqualTo(NOW);
    }

    @Test
    void revokedRefreshTokenMarksExpiredAndRequiresReconnect() {
        CredentialEncryptionService enc = encryption();
        UUID owner = UUID.randomUUID();
        ConnectedAccount a = account(owner, enc, NOW.minusSeconds(10), true);
        ConnectedAccountRepository repo = mock(ConnectedAccountRepository.class);
        when(repo.findByIdAndOwnerId(a.getId(), owner)).thenReturn(Optional.of(a));
        when(repo.findById(a.getId())).thenReturn(Optional.of(a));
        when(repo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        OAuthProviderClient client = mock(OAuthProviderClient.class);
        when(client.refresh(any(), any())).thenThrow(new OAuthProviderException(
                OAuthProviderException.Kind.INVALID_GRANT, 400, "invalid_grant"));
        OAuthTokenService svc = new OAuthTokenService(repo, client, enc, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatThrownBy(() -> svc.getValidAccessToken(owner, a.getId(), OAuthProvider.GOOGLE))
                .isInstanceOf(NonRetryableActionException.class)
                .hasMessageContaining("reconnection");
        assertThat(a.getStatus()).isEqualTo(ConnectedAccount.Status.EXPIRED);
        assertThat(a.getRefreshTokenEncrypted()).isNull();
    }

    @Test
    void transientRefreshFailureIsRetryable() {
        CredentialEncryptionService enc = encryption();
        UUID owner = UUID.randomUUID();
        ConnectedAccount a = account(owner, enc, NOW.minusSeconds(10), true);
        ConnectedAccountRepository repo = mock(ConnectedAccountRepository.class);
        when(repo.findByIdAndOwnerId(a.getId(), owner)).thenReturn(Optional.of(a));
        OAuthProviderClient client = mock(OAuthProviderClient.class);
        when(client.refresh(any(), any())).thenThrow(new OAuthProviderException(
                OAuthProviderException.Kind.TRANSIENT, 503, "down"));
        OAuthTokenService svc = new OAuthTokenService(repo, client, enc, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatThrownBy(() -> svc.getValidAccessToken(owner, a.getId(), OAuthProvider.GOOGLE))
                .isInstanceOf(RetryableActionException.class);
    }

    @Test
    void crossOwnerAccountIsNotConnected() {
        CredentialEncryptionService enc = encryption();
        ConnectedAccountRepository repo = mock(ConnectedAccountRepository.class);
        when(repo.findByIdAndOwnerId(any(), any())).thenReturn(Optional.empty());
        OAuthTokenService svc = new OAuthTokenService(repo, mock(OAuthProviderClient.class), enc,
                Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatThrownBy(() -> svc.getValidAccessToken(UUID.randomUUID(), UUID.randomUUID(), OAuthProvider.GOOGLE))
                .isInstanceOf(NonRetryableActionException.class)
                .satisfies(ex -> assertThat(((NonRetryableActionException) ex).errorCode())
                        .isEqualTo(OAuthTokenService.ACCOUNT_NOT_CONNECTED));
    }

    @Test
    void stateConsumeRejectsReplayAndWrongProvider() {
        CredentialEncryptionService enc = encryption();
        UUID owner = UUID.randomUUID();
        OAuthAuthorizationState state = new OAuthAuthorizationState(owner, OAuthProvider.GOOGLE,
                OAuthStateService.sha256Hex("raw-state-value"), "https://api.example/cb", "scope", NOW.plusSeconds(600));
        ReflectionTestUtils.setField(state, "id", UUID.randomUUID());
        state.setCodeVerifierEncrypted(enc.encryptWithAad(state.verifierAad(), "verifier-123"));
        OAuthStateRepository repo = mock(OAuthStateRepository.class);
        when(repo.findByStateHash(OAuthStateService.sha256Hex("raw-state-value"))).thenReturn(Optional.of(state));
        when(repo.consume(any(), any())).thenReturn(1, 0); // first wins, replay loses
        OAuthProperties props = new OAuthProperties(null, 10, null, null, null);
        OAuthStateService svc = new OAuthStateService(repo, enc, props, new SecureRandom(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        OAuthStateService.Consumed consumed = svc.consume("raw-state-value", OAuthProvider.GOOGLE);
        assertThat(consumed.ownerId()).isEqualTo(owner);
        assertThat(consumed.codeVerifier()).isEqualTo("verifier-123");
        assertThatThrownBy(() -> svc.consume("raw-state-value", OAuthProvider.GOOGLE))
                .isInstanceOf(com.trigrid.common.exception.TrigridException.class);
        assertThatThrownBy(() -> svc.consume("raw-state-value", OAuthProvider.SLACK))
                .isInstanceOf(com.trigrid.common.exception.TrigridException.class);
    }
}
