package com.trigrid.action.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.email.EmailMessage;
import com.trigrid.action.email.EmailTransport;
import com.trigrid.integration.ActionIntegration;
import com.trigrid.integration.IntegrationService;
import com.trigrid.integration.IntegrationStatus;
import com.trigrid.integration.IntegrationType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Sends an email through a user-owned SMTP integration. Secrets are decrypted
 * only for the outbound transport call and never included in errors or output.
 */
@Component
public class SendEmailHandler implements ActionHandler {

    public static final String TYPE = "ACTION_SEND_EMAIL";
    public static final String INVALID_NODE_CONFIG = "INVALID_NODE_CONFIG";
    public static final String INTEGRATION_NOT_FOUND = "INTEGRATION_NOT_FOUND";
    public static final String INTEGRATION_DISABLED = "INTEGRATION_DISABLED";
    public static final String INTEGRATION_INVALID = "INTEGRATION_INVALID";

    private static final Pattern EMAIL_ADDRESS = Pattern.compile("^[^@\\s,;<>]+@[^@\\s,;<>]+\\.[^@\\s,;<>]+$");
    private static final int MAX_RECIPIENTS = 10;
    private static final int MAX_ADDRESS_LENGTH = 254;
    private static final int MAX_SUBJECT_LENGTH = 500;
    private static final int MAX_BODY_CHARS = 256 * 1024;

    private final IntegrationService integrationService;
    private final EmailTransport emailTransport;

    public SendEmailHandler(IntegrationService integrationService, EmailTransport emailTransport) {
        this.integrationService = Objects.requireNonNull(integrationService, "integrationService");
        this.emailTransport = Objects.requireNonNull(emailTransport, "emailTransport");
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(JsonNode config) throws InvalidNodeConfigException {
        if (config == null || !config.isObject()) {
            throw new InvalidNodeConfigException("'config' must be an object");
        }
        if (parseIntegrationId(config) == null) {
            throw new InvalidNodeConfigException("'integrationId' must be a valid UUID");
        }
        if (!isNonBlankText(config.get("to"))) {
            throw new InvalidNodeConfigException("'to' is required");
        }
        if (!isNonBlankText(config.get("subject"))) {
            throw new InvalidNodeConfigException("'subject' is required");
        }
        if (!isNonBlankText(config.get("body"))) {
            throw new InvalidNodeConfigException("'body' is required");
        }
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        JsonNode config = ctx.resolvedConfig();
        if (config == null || !config.isObject()) {
            throw invalidConfig("Email action configuration is missing.");
        }
        UUID integrationId = parseIntegrationId(config);
        if (integrationId == null) {
            throw invalidConfig("'integrationId' must be a valid UUID.");
        }
        List<String> to = parseRecipients(config.get("to"), "to", true);
        List<String> cc = parseRecipients(config.get("cc"), "cc", false);
        if (to.size() + cc.size() > MAX_RECIPIENTS) {
            throw invalidConfig("Email action allows at most " + MAX_RECIPIENTS + " recipients.");
        }
        String subject = sanitizeHeader(requireText(config.get("subject"), "subject", MAX_SUBJECT_LENGTH));
        if (subject.isBlank()) {
            throw invalidConfig("'subject' must not be blank.");
        }
        String body = requireText(config.get("body"), "body", MAX_BODY_CHARS);

        if (ctx.ownerId() == null) {
            throw new NonRetryableActionException(INTEGRATION_NOT_FOUND, "Email integration is not available.");
        }
        ActionIntegration integration = integrationService
                .findForAction(ctx.ownerId(), integrationId)
                .orElseThrow(() -> new NonRetryableActionException(
                        INTEGRATION_NOT_FOUND, "SMTP integration was not found."));
        if (integration.type() != IntegrationType.SMTP) {
            throw new NonRetryableActionException(
                    INTEGRATION_NOT_FOUND, "SMTP integration was not found.");
        }
        if (integration.status() != IntegrationStatus.ACTIVE) {
            throw new NonRetryableActionException(
                    INTEGRATION_DISABLED, "SMTP integration is disabled.");
        }
        SmtpSettings settings = readSettings(integration.config());
        String password = null;
        if (settings.username() != null) {
            if (integration.credentialId() == null) {
                throw new NonRetryableActionException(
                        INTEGRATION_INVALID, "SMTP integration has no stored credential.");
            }
            try {
                password = integrationService.decryptCredential(ctx.ownerId(), integration.credentialId());
            } catch (RuntimeException ex) {
                throw new NonRetryableActionException(
                        INTEGRATION_INVALID, "SMTP integration credential could not be read.");
            }
        }
        String messageId = emailTransport.send(new EmailMessage(
                settings.host(),
                settings.port(),
                settings.startTls(),
                settings.username(),
                password,
                settings.fromAddress(),
                settings.fromName(),
                to,
                cc,
                subject,
                body));
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("status", "SENT");
        output.put("messageId", messageId);
        return ActionResult.success(output);
    }

    private static SmtpSettings readSettings(JsonNode config) {
        if (config == null || !config.isObject()) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "SMTP integration configuration is missing.");
        }
        String host = textOrNull(config.get("host"));
        JsonNode portNode = config.get("port");
        String fromAddress = textOrNull(config.get("fromAddress"));
        if (host == null
                || host.length() > 255
                || host.contains("://")
                || portNode == null
                || !portNode.isIntegralNumber()
                || portNode.asInt() < 1
                || portNode.asInt() > 65535
                || fromAddress == null
                || fromAddress.length() > MAX_ADDRESS_LENGTH
                || !EMAIL_ADDRESS.matcher(fromAddress).matches()) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "SMTP integration is missing required settings.");
        }
        JsonNode startTlsNode = config.get("startTls");
        boolean startTls = startTlsNode != null && startTlsNode.isBoolean() && startTlsNode.booleanValue();
        String username = textOrNull(config.get("username"));
        String fromName = textOrNull(config.get("fromName"));
        if (username != null && username.length() > 255) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "SMTP integration username is invalid.");
        }
        if (fromName != null) {
            fromName = sanitizeHeader(fromName.length() > 120 ? fromName.substring(0, 120) : fromName);
        }
        return new SmtpSettings(host, portNode.asInt(), startTls, username, fromAddress, fromName);
    }

    private static List<String> parseRecipients(JsonNode value, String field, boolean required) {
        if (value == null || value.isNull()) {
            if (required) {
                throw invalidConfig("'" + field + "' is required.");
            }
            return List.of();
        }
        if (!value.isTextual()) {
            throw invalidConfig("'" + field + "' must be a string.");
        }
        String raw = value.asText();
        if (raw.isBlank()) {
            if (required) {
                throw invalidConfig("'" + field + "' is required.");
            }
            return List.of();
        }
        if (raw.indexOf('\r') >= 0 || raw.indexOf('\n') >= 0) {
            throw invalidConfig("'" + field + "' must not contain line breaks.");
        }
        List<String> addresses = new ArrayList<>();
        for (String part : raw.split(",", -1)) {
            String address = part.trim();
            if (address.isEmpty()) {
                throw invalidConfig("'" + field + "' contains an empty address.");
            }
            if (address.length() > MAX_ADDRESS_LENGTH || !EMAIL_ADDRESS.matcher(address).matches()) {
                throw invalidConfig("'" + field + "' must contain valid email addresses.");
            }
            addresses.add(address);
        }
        return List.copyOf(addresses);
    }

    private static UUID parseIntegrationId(JsonNode config) {
        String value = textOrNull(config.get("integrationId"));
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String requireText(JsonNode value, String field, int maxLength) {
        if (value == null || !value.isTextual()) {
            throw invalidConfig("'" + field + "' must be a string.");
        }
        String text = value.asText();
        if (text.isBlank()) {
            throw invalidConfig("'" + field + "' is required.");
        }
        if (text.length() > maxLength) {
            throw invalidConfig("'" + field + "' exceeds the maximum length.");
        }
        return text;
    }

    private static String textOrNull(JsonNode value) {
        if (value == null || !value.isTextual()) {
            return null;
        }
        String text = value.asText().trim();
        return text.isEmpty() ? null : text;
    }

    private static boolean isNonBlankText(JsonNode value) {
        return value != null && value.isTextual() && !value.asText().isBlank();
    }

    private static String sanitizeHeader(String value) {
        return value.replace("\r", " ").replace("\n", " ").trim();
    }

    private static NonRetryableActionException invalidConfig(String message) {
        return new NonRetryableActionException(INVALID_NODE_CONFIG, message);
    }

    private record SmtpSettings(
            String host,
            int port,
            boolean startTls,
            String username,
            String fromAddress,
            String fromName) {}
}
