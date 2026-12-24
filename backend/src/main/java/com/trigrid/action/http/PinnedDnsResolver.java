package com.trigrid.action.http;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.hc.client5.http.DnsResolver;

/**
 * DNS resolver that only returns addresses previously validated by
 * {@link SsrfGuard}. It never falls back to the system resolver, so a request
 * cannot be rebound to an unvalidated address after the guard ran.
 */
final class PinnedDnsResolver implements DnsResolver {

    private static final long TTL_MILLIS = 60_000L;

    private final Map<String, Pinned> pinned = new ConcurrentHashMap<>();

    void register(String host, InetAddress[] addresses) {
        String key = key(host);
        pinned.put(key, new Pinned(addresses.clone(), System.currentTimeMillis() + TTL_MILLIS));
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        Pinned entry = pinned.get(key(host));
        if (entry == null || entry.expiresAt() < System.currentTimeMillis()) {
            throw new UnknownHostException("Destination host is not pinned.");
        }
        return entry.addresses().clone();
    }

    @Override
    public String resolveCanonicalHostname(String host) throws UnknownHostException {
        Pinned entry = pinned.get(key(host));
        if (entry == null || entry.expiresAt() < System.currentTimeMillis()) {
            throw new UnknownHostException("Destination host is not pinned.");
        }
        return entry.addresses()[0].getHostAddress();
    }

    void prune() {
        long now = System.currentTimeMillis();
        pinned.entrySet().removeIf(entry -> entry.getValue().expiresAt() < now);
    }

    private static String key(String host) {
        return host == null ? "" : host.toLowerCase(Locale.ROOT);
    }

    private record Pinned(InetAddress[] addresses, long expiresAt) {}
}
