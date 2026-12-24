package com.trigrid.action.email;

/**
 * Transport boundary for outbound email so action handlers can be unit tested
 * without a live SMTP server. Implementations translate transport failures into
 * {@code RetryableActionException} or {@code NonRetryableActionException}.
 */
public interface EmailTransport {

    String send(EmailMessage message);
}
