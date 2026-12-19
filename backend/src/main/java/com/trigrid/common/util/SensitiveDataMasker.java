package com.trigrid.common.util;

/**
 * Masks sensitive keys (passwords, tokens, API keys, authorization headers)
 * before writing execution logs, step inputs/outputs, or error messages.
 */
public interface SensitiveDataMasker {

    String MASK = "***";

    String maskText(String input);
}

