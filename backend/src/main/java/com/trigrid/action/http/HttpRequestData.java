package com.trigrid.action.http;

import java.util.Map;

/** Normalized outbound HTTP request consumed by {@link HttpTransport}. */
public record HttpRequestData(
        String method,
        String url,
        Map<String, String> headers,
        byte[] body,
        int timeoutMs) {

    public HttpRequestData {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        body = body == null ? null : body.clone();
    }
}
