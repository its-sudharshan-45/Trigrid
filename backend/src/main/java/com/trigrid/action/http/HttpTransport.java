package com.trigrid.action.http;

/**
 * Transport seam for {@code ACTION_HTTP_REQUEST} so handlers can be unit tested
 * without performing network I/O. Implementations throw action exceptions with
 * sanitized messages only.
 */
public interface HttpTransport {

    HttpResponseData send(HttpRequestData request);
}
