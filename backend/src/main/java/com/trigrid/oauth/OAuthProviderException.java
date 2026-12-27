package com.trigrid.oauth;

/** Sanitized provider failure. Messages never contain tokens, codes or secrets. */
public class OAuthProviderException extends RuntimeException {

    public enum Kind { INVALID_GRANT, INVALID_CLIENT, AUTHORIZATION_FAILED, RATE_LIMITED, TRANSIENT, REJECTED }

    private final Kind kind;
    private final Integer httpStatus;

    public OAuthProviderException(Kind kind, Integer httpStatus, String message) {
        super(message);
        this.kind = kind;
        this.httpStatus = httpStatus;
    }

    public Kind kind() { return kind; }
    public Integer httpStatus() { return httpStatus; }
}
