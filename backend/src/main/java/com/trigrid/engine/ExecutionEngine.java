package com.trigrid.engine;

import java.util.UUID;

/**
 * Core workflow execution engine boundary.
 * Orchestrates graph traversal, context reconstruction, expression resolution,
 * condition evaluation, and action execution without coupling to HTTP or queue transport.
 */
public interface ExecutionEngine {

    void run(UUID executionId);
}

