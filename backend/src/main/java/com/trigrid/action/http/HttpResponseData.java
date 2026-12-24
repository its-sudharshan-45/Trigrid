package com.trigrid.action.http;

import java.util.Map;

/** Bounded HTTP response returned by {@link HttpTransport}. */
public record HttpResponseData(
        int status,
        Map<String, String> headers,
        byte[] body,
        boolean truncated) {

    public HttpResponseData {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        body = body == null ? new byte[0] : body.clone();
    }
}
