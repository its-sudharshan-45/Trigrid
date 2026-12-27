package com.trigrid.oauth;

/**
 * Phase 8: seam over provider token/identity endpoints so services are unit
 * testable with mocks. Implementations must never log codes or tokens.
 */
public interface OAuthProviderClient {

    record TokenResponse(String accessToken, String refreshToken, Long expiresInSeconds,
                         String tokenType, String scopes) {}

    record ExternalIdentity(String externalAccountId, String externalTeamId,
                            String displayName, String email) {}

    TokenResponse exchangeCode(OAuthProvider provider, String code, String codeVerifier, String redirectUri);

    TokenResponse refresh(OAuthProvider provider, String refreshToken);

    /** Best-effort; implementations swallow provider errors where the contract allows. */
    void revoke(OAuthProvider provider, String accessToken);

    ExternalIdentity fetchIdentity(OAuthProvider provider, String accessToken);
}
