package com.trigrid.ai;

/** AI provider transport/HTTP failure. Message never contains request bodies or keys. */
public class AiProviderException extends RuntimeException {

    private final boolean retryable;
    private final int statusCode;

    public AiProviderException(String message, boolean retryable, int statusCode) {
        super(message);
        this.retryable = retryable;
        this.statusCode = statusCode;
    }

    public AiProviderException(String message, boolean retryable, int statusCode, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
        this.statusCode = statusCode;
    }

    public boolean retryable() { return retryable; }
    public int statusCode() { return statusCode; }
}
