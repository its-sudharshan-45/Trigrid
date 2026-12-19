package com.trigrid.action;

public class InvalidNodeConfigException extends RuntimeException {

    public InvalidNodeConfigException(String message) {
        super(message);
    }

    public InvalidNodeConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}

