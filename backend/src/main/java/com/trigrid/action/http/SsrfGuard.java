package com.trigrid.action.http;

import com.trigrid.action.NonRetryableActionException;
import com.trigrid.config.ExecutionProperties;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * SSRF destination guard per 07_SECURITY.md §8: only http/https on allow-listed
 * ports, no credentials, no internal names, and every resolved IP must be
 * publicly routable. DNS is resolved once here and pinned by the client.
 */
@Component
public class SsrfGuard {

    public static final String DESTINATION_BLOCKED = "DESTINATION_BLOCKED";

    private static final Pattern IPV4_DOTTED = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern NUMERIC_HOST = Pattern.compile("^[0-9.]+$");

    private final List<Integer> allowedPorts;

    public SsrfGuard(ExecutionProperties properties) {
        Objects.requireNonNull(properties, "properties");
        this.allowedPorts = properties.httpAllowedPorts();
    }

    public ValidatedTarget validate(String rawUrl) {
        URI uri = parseUri(rawUrl);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw blocked("Destination scheme is not allowed.");
        }
        if (uri.getRawUserInfo() != null || uri.getUserInfo() != null) {
            throw blocked("Destination URLs must not include credentials.");
        }
        String rawAuthority = uri.getRawAuthority();
        if (rawAuthority != null && rawAuthority.indexOf('@') >= 0) {
            throw blocked("Destination URLs must not include credentials.");
        }
        String host = normalizeHost(uri.getHost());
        if (host == null) {
            throw blocked("Destination must include a valid host.");
        }
        int port = effectivePort(scheme, uri.getPort());
        if (!allowedPorts.contains(port)) {
            throw blocked("Destination port is not allowed.");
        }
        checkHostname(host);
        InetAddress[] addresses = resolve(host);
        if (addresses.length == 0) {
            throw blocked("Destination host could not be resolved.");
        }
        for (InetAddress address : addresses) {
            if (isBlockedAddress(address)) {
                throw blocked("Destination address is blocked.");
            }
        }
        return new ValidatedTarget(uri, host, port, addresses);
    }

    private static URI parseUri(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || !rawUrl.equals(rawUrl.trim())) {
            throw blocked("Destination URL is missing or invalid.");
        }
        if (rawUrl.length() > 4096) {
            throw blocked("Destination URL is too long.");
        }
        for (int i = 0; i < rawUrl.length(); i++) {
            char c = rawUrl.charAt(i);
            if (c <= 0x20 || c == 0x7f) {
                throw blocked("Destination URL contains invalid characters.");
            }
        }
        try {
            URI uri = new URI(rawUrl);
            if (uri.getHost() == null || uri.getRawFragment() != null) {
                if (uri.getRawFragment() != null) {
                    throw blocked("Destination URL must not include a fragment.");
                }
                throw blocked("Destination must include a valid host.");
            }
            return uri;
        } catch (URISyntaxException ex) {
            throw blocked("Destination URL is invalid.");
        }
    }

    private static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]") && normalized.length() > 2) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        while (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private static int effectivePort(String scheme, int explicitPort) {
        if (explicitPort >= 0) {
            return explicitPort;
        }
        return "https".equals(scheme) ? 443 : 80;
    }

    private static void checkHostname(String host) {
        if (host.equals("localhost")
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".internal")
                || host.endsWith(".home.arpa")) {
            throw blocked("Destination host is not allowed.");
        }
        if (host.indexOf(':') >= 0) {
            return; // IPv6 literal; validated by address range checks after parsing.
        }
        if (IPV4_DOTTED.matcher(host).matches()) {
            return;
        }
        if (NUMERIC_HOST.matcher(host).matches()) {
            throw blocked("Destination host is not a valid address.");
        }
        if (!host.contains(".")) {
            throw blocked("Destination host is not allowed.");
        }
    }

    private static InetAddress[] resolve(String host) {
        try {
            return InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            throw blocked("Destination host could not be resolved.");
        }
    }

    public static boolean isBlockedAddress(InetAddress address) {
        if (address == null) {
            return true;
        }
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return isBlockedIpv4(bytes, 0);
        }
        if (bytes.length == 16) {
            if (isIpv4Mapped(bytes) || isIpv4Compatible(bytes)) {
                return isBlockedIpv4(bytes, 12);
            }
            int b0 = bytes[0] & 0xff;
            int b1 = bytes[1] & 0xff;
            if ((b0 & 0xfe) == 0xfc) {
                return true; // fc00::/7 unique local
            }
            if (b0 == 0xfe && (b1 & 0xc0) == 0x80) {
                return true; // fe80::/10 link-local
            }
            if (b0 == 0xfe && (b1 & 0xc0) == 0xc0) {
                return true; // fec0::/10 site-local
            }
            if (b0 == 0xff) {
                return true; // multicast
            }
            if (b0 == 0x20 && b1 == 0x01 && (bytes[2] & 0xff) == 0x0d && (bytes[3] & 0xff) == 0xb8) {
                return true; // 2001:db8::/32 documentation
            }
            if (b0 == 0x20 && b1 == 0x02) {
                return true; // 2002::/16 6to4 can embed private IPv4
            }
            if (b0 == 0x00 && b1 == 0x64 && (bytes[2] & 0xff) == 0xff && (bytes[3] & 0xff) == 0x9b) {
                return true; // 64:ff9b::/96 NAT64 can embed private IPv4
            }
            return false;
        }
        return true;
    }

    private static boolean isIpv4Mapped(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return (bytes[10] & 0xff) == 0xff && (bytes[11] & 0xff) == 0xff;
    }

    private static boolean isIpv4Compatible(byte[] bytes) {
        for (int i = 0; i < 12; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        int b12 = bytes[12] & 0xff;
        int b13 = bytes[13] & 0xff;
        int b14 = bytes[14] & 0xff;
        int b15 = bytes[15] & 0xff;
        return !(b12 == 0 && b13 == 0 && b14 == 0 && (b15 == 0 || b15 == 1));
    }

    private static boolean isBlockedIpv4(byte[] bytes, int offset) {
        int b0 = bytes[offset] & 0xff;
        int b1 = bytes[offset + 1] & 0xff;
        int b2 = bytes[offset + 2] & 0xff;
        if (b0 == 0) {
            return true; // 0.0.0.0/8
        }
        if (b0 == 10) {
            return true;
        }
        if (b0 == 100 && b1 >= 64 && b1 <= 127) {
            return true; // 100.64.0.0/10 CGNAT
        }
        if (b0 == 127) {
            return true;
        }
        if (b0 == 169 && b1 == 254) {
            return true; // link-local / cloud metadata
        }
        if (b0 == 172 && b1 >= 16 && b1 <= 31) {
            return true;
        }
        if (b0 == 192 && b1 == 168) {
            return true;
        }
        if (b0 == 192 && b1 == 0 && b2 == 0) {
            return true; // 192.0.0.0/24
        }
        if (b0 == 192 && b1 == 0 && b2 == 2) {
            return true; // 192.0.2.0/24 documentation
        }
        if (b0 == 192 && b1 == 88 && b2 == 99) {
            return true; // 192.88.99.0/24 6to4 relay
        }
        if (b0 == 198 && (b1 == 18 || b1 == 19)) {
            return true; // 198.18.0.0/15 benchmarking
        }
        if (b0 == 198 && b1 == 51 && b2 == 100) {
            return true; // 198.51.100.0/24 documentation
        }
        if (b0 == 203 && b1 == 0 && b2 == 113) {
            return true; // 203.0.113.0/24 documentation
        }
        if (b0 >= 224) {
            return true; // multicast, reserved, broadcast
        }
        return false;
    }

    private static NonRetryableActionException blocked(String message) {
        return new NonRetryableActionException(DESTINATION_BLOCKED, message);
    }

    public record ValidatedTarget(URI uri, String host, int port, InetAddress[] addresses) {}
}
