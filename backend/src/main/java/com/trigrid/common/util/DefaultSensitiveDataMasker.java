package com.trigrid.common.util;

import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Default text redaction for secrets, tokens, and credentials.
 *
 * <p>Used on log messages, error messages, and embedded string values before
 * persistence. Replacement is always the fixed {@link #MASK} marker, so partially
 * known secrets are never echoed back.</p>
 */
@Component
public class DefaultSensitiveDataMasker implements SensitiveDataMasker {

    private static final Pattern AUTH_SCHEME = Pattern.compile(
            "(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]{3,}");
    private static final Pattern JWT = Pattern.compile(
            "\\beyJ[A-Za-z0-9_-]{4,}\\.[A-Za-z0-9_-]{4,}\\.[A-Za-z0-9_-]{4,}\\b");
    private static final Pattern WEBHOOK_TOKEN = Pattern.compile("\\btrg_[A-Za-z0-9_-]{8,}\\b");
    private static final Pattern QUERY_SECRET = Pattern.compile(
            "(?i)([?&](?:access_token|token|api[_-]?key|secret|password|passwd|signature)=)[^&\\s#]+");
    private static final Pattern ASSIGNMENT_SECRET = Pattern.compile(
            "(?i)\\b(password|passwd|passphrase|secret|token|api[_-]?key|authorization|credential|cookie)"
                    + "(\\s*[:=]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;}&]+)");

    @Override
    public String maskText(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        String masked = AUTH_SCHEME.matcher(input).replaceAll("$1 " + MASK);
        masked = JWT.matcher(masked).replaceAll(MASK);
        masked = WEBHOOK_TOKEN.matcher(masked).replaceAll(MASK);
        masked = QUERY_SECRET.matcher(masked).replaceAll("$1" + MASK);
        masked = ASSIGNMENT_SECRET.matcher(masked).replaceAll("$1$2" + MASK);
        return masked;
    }
}
