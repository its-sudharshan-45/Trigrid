package com.trigrid.auth;

import com.trigrid.common.exception.ErrorCode;

/**
 * Raised when a presented access token is expired or otherwise invalid.
 * The message is intentionally generic; details are not exposed to clients.
 */
public class JwtValidationException extends RuntimeException {

    private final ErrorCode errorCode;

    public JwtValidationException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }
}
