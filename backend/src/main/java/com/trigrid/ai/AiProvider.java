package com.trigrid.ai;

import java.util.List;

/**
 * Phase 9: provider-independent AI chat abstraction. Business logic depends
 * only on this interface, so the concrete provider (OpenAI-compatible HTTP,
 * a test fake, a local model gateway) can change without touching services.
 * Implementations must never be given credentials or tokens belonging to
 * other systems; callers sanitize context before building messages.
 */
public interface AiProvider {

    record Message(String role, String content) {}

    record Result(String content) {}

    Result complete(List<Message> messages);
}
