package com.trigrid.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.util.SensitiveJsonMasker;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates non-secret integration configuration and rejects attempts to place
 * secrets inside {@code config} instead of the write-only {@code secret} field.
 */
final class IntegrationConfigValidator {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern HOST = Pattern.compile("^[A-Za-z0-9._:-]{1,255}$");
    private static final Pattern HEADER_NAME = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
    private static final Set<String> SMTP_FIELDS =
            Set.of("host", "port", "startTls", "username", "fromAddress", "fromName");
    private static final Set<String> HTTP_FIELDS = Set.of("baseUrl", "authType", "apiKeyHeader");
    private static final Set<String> AUTH_TYPES = Set.of("BEARER", "API_KEY", "NONE");
    private static final Set<String> FORBIDDEN_API_KEY_HEADERS = Set.of(
            "host", "content-length", "connection", "transfer-encoding", "cookie", "authorization");

    private IntegrationConfigValidator() {
        // Utility.
    }

    record ValidatedConfig(JsonNode config, CredentialType credentialType) {}

    static ValidatedConfig validate(IntegrationType type, JsonNode config) {
        List<FieldViolation> violations = new ArrayList<>();
        if (type == null) {
            violations.add(new FieldViolation("type", "is required"));
            throw new ValidationException(violations);
        }
        if (config == null || !config.isObject()) {
            violations.add(new FieldViolation("config", "must be a JSON object"));
            throw new ValidationException(violations);
        }
        rejectSensitiveFields(config, violations);
        return switch (type) {
            case SMTP -> validateSmtp(config, violations);
            case HTTP_API -> validateHttp(config, violations);
        };
    }

    private static void rejectSensitiveFields(JsonNode config, List<FieldViolation> violations) {
        Iterator<Map.Entry<String, JsonNode>> fields = config.fields();
        while (fields.hasNext()) {
            String key = fields.next().getKey();
            if (SensitiveJsonMasker.isSensitiveKey(key)) {
                violations.add(new FieldViolation(
                        "config." + key, "secrets must be supplied via the write-only 'secret' field"));
            }
        }
    }

    private static ValidatedConfig validateSmtp(JsonNode config, List<FieldViolation> violations) {
        rejectUnknownFields(config, SMTP_FIELDS, violations);
        String host = requireText(config, "host", violations);
        if (host != null) {
            if (host.length() > 255 || !HOST.matcher(host).matches() || host.contains("://")) {
                violations.add(new FieldViolation("config.host", "must be a valid hostname"));
            }
        }
        Long port = requireIntegral(config, "port", violations);
        if (port != null && (port < 1 || port > 65535)) {
            violations.add(new FieldViolation("config.port", "must be between 1 and 65535"));
        }
        JsonNode startTls = config.get("startTls");
        if (startTls != null && !startTls.isNull() && !startTls.isBoolean()) {
            violations.add(new FieldViolation("config.startTls", "must be a boolean"));
        }
        optionalText(config, "username", 255, violations);
        String fromAddress = requireText(config, "fromAddress", violations);
        if (fromAddress != null) {
            if (fromAddress.length() > 254 || !EMAIL.matcher(fromAddress).matches()) {
                violations.add(new FieldViolation("config.fromAddress", "must be a valid email address"));
            }
        }
        optionalText(config, "fromName", 120, violations);
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }
        return new ValidatedConfig(config.deepCopy(), CredentialType.SMTP_PASSWORD);
    }

    private static ValidatedConfig validateHttp(JsonNode config, List<FieldViolation> violations) {
        rejectUnknownFields(config, HTTP_FIELDS, violations);
        String baseUrl = requireText(config, "baseUrl", violations);
        if (baseUrl != null) {
            validateBaseUrl(baseUrl, violations);
        }
        String authType = "BEARER";
        JsonNode authTypeNode = config.get("authType");
        if (authTypeNode != null && !authTypeNode.isNull()) {
            if (!authTypeNode.isTextual() || !AUTH_TYPES.contains(authTypeNode.asText())) {
                violations.add(new FieldViolation(
                        "config.authType", "must be one of API_KEY, BEARER, NONE"));
            } else {
                authType = authTypeNode.asText();
            }
        }
        JsonNode header = config.get("apiKeyHeader");
        if (header != null && !header.isNull()) {
            if (!header.isTextual() || !HEADER_NAME.matcher(header.asText()).matches()) {
                violations.add(new FieldViolation(
                        "config.apiKeyHeader", "must be a valid HTTP header name"));
            } else if (FORBIDDEN_API_KEY_HEADERS.contains(header.asText().toLowerCase(Locale.ROOT))) {
                violations.add(new FieldViolation(
                        "config.apiKeyHeader", "must not be a reserved HTTP header"));
            }
        }
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }
        CredentialType credentialType = switch (authType) {
            case "NONE" -> null;
            case "API_KEY" -> CredentialType.API_KEY;
            default -> CredentialType.BEARER_TOKEN;
        };
        return new ValidatedConfig(config.deepCopy(), credentialType);
    }

    private static void validateBaseUrl(String value, List<FieldViolation> violations) {
        if (value.length() > 2048) {
            violations.add(new FieldViolation("config.baseUrl", "must be at most 2048 characters"));
            return;
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null
                    || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                violations.add(new FieldViolation("config.baseUrl", "must use http or https"));
            } else if (uri.getHost() == null || uri.getHost().isBlank()) {
                violations.add(new FieldViolation("config.baseUrl", "must include a host"));
            } else if (uri.getUserInfo() != null) {
                violations.add(new FieldViolation("config.baseUrl", "must not include credentials"));
            } else if (uri.getFragment() != null) {
                violations.add(new FieldViolation("config.baseUrl", "must not include a fragment"));
            } else if (uri.getPort() > 65535) {
                violations.add(new FieldViolation("config.baseUrl", "has an invalid port"));
            }
        } catch (URISyntaxException ex) {
            violations.add(new FieldViolation("config.baseUrl", "must be a valid URL"));
        }
    }

    private static void rejectUnknownFields(
            JsonNode config, Set<String> allowed, List<FieldViolation> violations) {
        Iterator<String> names = config.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) {
                violations.add(new FieldViolation("config." + name, "is not a supported setting"));
            }
        }
    }

    private static String requireText(JsonNode config, String field, List<FieldViolation> violations) {
        JsonNode value = config.get(field);
        if (value == null || value.isNull() || (value.isTextual() && value.asText().isBlank())) {
            violations.add(new FieldViolation("config." + field, "is required"));
            return null;
        }
        if (!value.isTextual()) {
            violations.add(new FieldViolation("config." + field, "must be a string"));
            return null;
        }
        return value.asText().trim();
    }

    private static void optionalText(
            JsonNode config, String field, int maxLength, List<FieldViolation> violations) {
        JsonNode value = config.get(field);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isTextual()) {
            violations.add(new FieldViolation("config." + field, "must be a string"));
        } else if (value.asText().length() > maxLength) {
            violations.add(new FieldViolation(
                    "config." + field, "must be at most " + maxLength + " characters"));
        }
    }

    private static Long requireIntegral(JsonNode config, String field, List<FieldViolation> violations) {
        JsonNode value = config.get(field);
        if (value == null || value.isNull()) {
            violations.add(new FieldViolation("config." + field, "is required"));
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            violations.add(new FieldViolation("config." + field, "must be an integer"));
            return null;
        }
        return value.longValue();
    }
}
