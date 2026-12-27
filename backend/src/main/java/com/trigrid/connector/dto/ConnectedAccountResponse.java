package com.trigrid.connector.dto;

import com.trigrid.oauth.ConnectedAccount;
import java.time.Instant;
import java.util.UUID;

/** Safe projection of a connected account: identity + status only, never tokens. */
public record ConnectedAccountResponse(
        UUID id,
        String provider,
        String displayName,
        String email,
        String externalAccountId,
        String externalTeamId,
        String status,
        String grantedScopes,
        Instant accessExpiresAt,
        Instant lastRefreshedAt,
        Instant createdAt,
        Instant updatedAt) {

    public static ConnectedAccountResponse from(ConnectedAccount a) {
        return new ConnectedAccountResponse(
                a.getId(), a.getProvider().key(), a.getDisplayName(), a.getEmail(),
                a.getExternalAccountId(), a.getExternalTeamId(), a.getStatus().name(),
                a.getGrantedScopes(), a.getAccessExpiresAt(), a.getLastRefreshedAt(),
                a.getCreatedAt(), a.getUpdatedAt());
    }
}
