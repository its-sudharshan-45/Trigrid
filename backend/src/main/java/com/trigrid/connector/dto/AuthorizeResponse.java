package com.trigrid.connector.dto;

import com.trigrid.oauth.OAuthFlowService;
import java.time.Instant;

public record AuthorizeResponse(String authorizationUrl, Instant expiresAt) {
    public static AuthorizeResponse from(OAuthFlowService.AuthorizeResult r) {
        return new AuthorizeResponse(r.authorizationUrl(), r.expiresAt());
    }
}
