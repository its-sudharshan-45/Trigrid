package com.trigrid.action.email;

import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Jakarta Mail SMTP transport with bounded connect/read timeouts and strict
 * error classification per 06_WORKFLOW_ENGINE.md §10.3. Raw SMTP responses are
 * never surfaced to callers or logs because they can echo recipient content.
 */
@Component
public class SmtpEmailTransport implements EmailTransport {

    public static final String SMTP_AUTH_FAILED = "SMTP_AUTH_FAILED";
    public static final String SMTP_REJECTED = "SMTP_REJECTED";
    public static final String SMTP_UNAVAILABLE = "SMTP_UNAVAILABLE";

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final int WRITE_TIMEOUT_MS = 10000;
    private static final int SMTP_PERMANENT_ERROR = 500;

    @Override
    public String send(EmailMessage message) {
        Objects.requireNonNull(message, "message");
        boolean authenticate = message.username() != null && !message.username().isBlank();
        Properties properties = new Properties();
        properties.put("mail.smtp.host", message.host());
        properties.put("mail.smtp.port", Integer.toString(message.port()));
        properties.put("mail.smtp.auth", Boolean.toString(authenticate));
        properties.put("mail.smtp.starttls.enable", Boolean.toString(message.startTls()));
        properties.put("mail.smtp.starttls.required", Boolean.toString(message.startTls()));
        properties.put("mail.smtp.ssl.checkserveridentity", "true");
        properties.put("mail.smtp.connectiontimeout", Integer.toString(CONNECT_TIMEOUT_MS));
        properties.put("mail.smtp.timeout", Integer.toString(READ_TIMEOUT_MS));
        properties.put("mail.smtp.writetimeout", Integer.toString(WRITE_TIMEOUT_MS));
        Session session = Session.getInstance(properties);
        try {
            MimeMessage mime = buildMessage(session, message);
            try (Transport transport = session.getTransport("smtp")) {
                if (authenticate) {
                    String password = message.password() == null ? "" : message.password();
                    transport.connect(message.host(), message.port(), message.username(), password);
                } else {
                    transport.connect();
                }
                transport.sendMessage(mime, mime.getAllRecipients());
            }
            String messageId = mime.getMessageID();
            if (messageId == null || messageId.isBlank()) {
                messageId = "<" + UUID.randomUUID() + "@trigrid.local>";
            }
            return messageId;
        } catch (java.io.UnsupportedEncodingException ex) {
            throw new NonRetryableActionException(
                    SMTP_REJECTED, "SMTP server rejected the message.");
        } catch (AuthenticationFailedException ex) {
            throw new NonRetryableActionException(
                    SMTP_AUTH_FAILED, "SMTP authentication failed.");
        } catch (SendFailedException ex) {
            throw classifySendFailure(ex);
        } catch (MessagingException | RuntimeException ex) {
            if (hasPermanentReplyCode(ex)) {
                throw new NonRetryableActionException(
                        SMTP_REJECTED, "SMTP server rejected the message.");
            }
            throw new RetryableActionException(
                    SMTP_UNAVAILABLE, "SMTP server is temporarily unavailable.");
        }
    }

    private static MimeMessage buildMessage(Session session, EmailMessage message)
            throws MessagingException, java.io.UnsupportedEncodingException {
        MimeMessage mime = new MimeMessage(session);
        InternetAddress from = message.fromName() == null || message.fromName().isBlank()
                ? new InternetAddress(message.fromAddress())
                : new InternetAddress(message.fromAddress(), message.fromName(), StandardCharsets.UTF_8.name());
        mime.setFrom(from);
        mime.setRecipients(Message.RecipientType.TO, toAddresses(message.to()));
        if (!message.cc().isEmpty()) {
            mime.setRecipients(Message.RecipientType.CC, toAddresses(message.cc()));
        }
        mime.setSubject(sanitizeHeader(message.subject()), StandardCharsets.UTF_8.name());
        mime.setText(message.body() == null ? "" : message.body(), StandardCharsets.UTF_8.name());
        mime.saveChanges();
        return mime;
    }

    private static InternetAddress[] toAddresses(List<String> addresses) throws MessagingException {
        List<InternetAddress> result = new ArrayList<>(addresses.size());
        for (String address : addresses) {
            result.add(new InternetAddress(address, false));
        }
        return result.toArray(InternetAddress[]::new);
    }

    private static String sanitizeHeader(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\r", " ").replace("\n", " ").trim();
    }

    private static RuntimeException classifySendFailure(SendFailedException ex) {
        if (ex.getInvalidAddresses() != null && ex.getInvalidAddresses().length > 0) {
            return new NonRetryableActionException(
                    SMTP_REJECTED, "SMTP server rejected a recipient address.");
        }
        if (hasPermanentReplyCode(ex)) {
            return new NonRetryableActionException(
                    SMTP_REJECTED, "SMTP server rejected the message.");
        }
        return new RetryableActionException(
                SMTP_UNAVAILABLE, "SMTP server is temporarily unavailable.");
    }

    private static boolean hasPermanentReplyCode(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 8) {
            if (current instanceof MessagingException messaging) {
                if (containsPermanentSmtpReply(messaging.getMessage())) {
                    return true;
                }
                Exception next = messaging.getNextException();
                current = next != null ? next : messaging.getCause();
            } else {
                current = current.getCause();
            }
            depth++;
        }
        return false;
    }

    private static boolean containsPermanentSmtpReply(String message) {
        if (message == null) {
            return false;
        }
        // SMTP permanent failures begin with a 5xx reply code in JavaMail messages.
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("(?:^|\\D)(5\\d\\d)(?:\\s|$)").matcher(message);
        return matcher.find();
    }
}
