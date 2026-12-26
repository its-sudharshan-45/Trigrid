package com.trigrid.action.http;

import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.common.port.OutboundHttpTestPort;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Phase 7: connectivity probe behind {@link OutboundHttpTestPort}. Uses the
 * SSRF-guarded {@link HttpTransport}; response bodies are discarded.
 */
@Component
public class OutboundHttpTestPortImpl implements OutboundHttpTestPort {

    private final HttpTransport httpTransport;

    public OutboundHttpTestPortImpl(HttpTransport httpTransport) {
        this.httpTransport = Objects.requireNonNull(httpTransport, "httpTransport");
    }

    @Override
    public TestResult testGet(String url, Map<String, String> headers, int timeoutMs) {
        long started = System.nanoTime();
        try {
            HttpResponseData response = httpTransport.send(new HttpRequestData(
                    "GET", url, headers == null ? Map.of() : new LinkedHashMap<>(headers), null, timeoutMs));
            long latency = (System.nanoTime() - started) / 1_000_000;
            boolean ok = response.status() >= 200 && response.status() < 400;
            return new TestResult(ok, response.status(), latency, ok ? null : "INTEGRATION_TEST_FAILED");
        } catch (RetryableActionException ex) {
            return new TestResult(false, null, elapsed(started), ex.errorCode());
        } catch (NonRetryableActionException ex) {
            return new TestResult(false, null, elapsed(started), ex.errorCode());
        } catch (RuntimeException ex) {
            return new TestResult(false, null, elapsed(started), "HTTP_UNAVAILABLE");
        }
    }

    private static long elapsed(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
