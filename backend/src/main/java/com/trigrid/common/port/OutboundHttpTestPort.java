package com.trigrid.common.port;

import java.util.Map;

/**
 * Phase 7: connectivity-test probe for HTTP integrations, implemented in the
 * action module (which owns the SSRF-guarded transport) so {@code integration}
 * does not depend on {@code action}. Never returns a response body or secrets.
 */
public interface OutboundHttpTestPort {

    TestResult testGet(String url, Map<String, String> headers, int timeoutMs);

    record TestResult(boolean ok, Integer statusCode, long latencyMs, String errorCode) {}
}
