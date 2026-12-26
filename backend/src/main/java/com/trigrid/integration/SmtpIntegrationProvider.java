package com.trigrid.integration;

import java.util.List;
import org.springframework.stereotype.Component;

/** Phase 7: metadata for SMTP integrations used by the Send Email action. */
@Component
public class SmtpIntegrationProvider implements IntegrationProvider {

    @Override
    public IntegrationType type() {
        return IntegrationType.SMTP;
    }

    @Override
    public String displayName() {
        return "SMTP";
    }

    @Override
    public String description() {
        return "Send email through an SMTP server using the Send Email action.";
    }

    @Override
    public List<String> authTypes() {
        return List.of("SMTP_PASSWORD");
    }

    @Override
    public boolean requiresSecret() {
        return true;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return List.of(
                new FieldDescriptor("host", "Host", "text", true, "e.g. smtp.example.com"),
                new FieldDescriptor("port", "Port", "number", true, "e.g. 587"),
                new FieldDescriptor("startTls", "Use STARTTLS", "boolean", false, ""),
                new FieldDescriptor("username", "Username", "text", false, ""),
                new FieldDescriptor("fromAddress", "From address", "text", true, "e.g. no-reply@example.com"),
                new FieldDescriptor("fromName", "From name", "text", false, "e.g. Trigrid"));
    }
}
