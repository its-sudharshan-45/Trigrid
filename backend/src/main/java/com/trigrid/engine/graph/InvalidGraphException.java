package com.trigrid.engine.graph;

/** Raised when a persisted workflow definition cannot be executed as a graph. */
public class InvalidGraphException extends RuntimeException {

    public InvalidGraphException(String message) {
        super(message);
    }

    public InvalidGraphException(String message, Throwable cause) {
        super(message, cause);
    }
}
