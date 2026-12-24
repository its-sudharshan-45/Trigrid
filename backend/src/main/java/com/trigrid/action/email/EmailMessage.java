package com.trigrid.action.email;

import java.util.List;

/** Fully resolved SMTP request passed to an {@link EmailTransport}. */
public record EmailMessage(
        String host,
        int port,
        boolean startTls,
        String username,
        String password,
        String fromAddress,
        String fromName,
        List<String> to,
        List<String> cc,
        String subject,
        String body) {

    public EmailMessage {
        to = to == null ? List.of() : List.copyOf(to);
        cc = cc == null ? List.of() : List.copyOf(cc);
    }
}
