package com.trigrid.action.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trigrid.action.NonRetryableActionException;
import com.trigrid.config.ExecutionProperties;
import java.net.InetAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class SsrfGuardTest {

    private final SsrfGuard guard = new SsrfGuard(
            new ExecutionProperties(null, null, null, null, null, List.of(80, 443), false, null, null, null, null, null, null, null, null, null, null));

    @Test
    void blocksPrivateLoopbackAndLinkLocalIpLiterals() {
        assertThatThrownBy(() -> guard.validate("http://127.0.0.1/admin"))
                .isInstanceOf(NonRetryableActionException.class);
        assertThatThrownBy(() -> guard.validate("http://10.0.0.5/"))
                .isInstanceOf(NonRetryableActionException.class);
        assertThatThrownBy(() -> guard.validate("http://192.168.1.20/"))
                .isInstanceOf(NonRetryableActionException.class);
        assertThatThrownBy(() -> guard.validate("http://169.254.169.254/latest/meta-data/"))
                .isInstanceOf(NonRetryableActionException.class);
        assertThatThrownBy(() -> guard.validate("http://[::1]/"))
                .isInstanceOf(NonRetryableActionException.class);
    }

    @Test
    void blocksLocalhostNamesAndNonStandardPorts() {
        assertThatThrownBy(() -> guard.validate("http://localhost/admin"))
                .isInstanceOf(NonRetryableActionException.class);
        assertThatThrownBy(() -> guard.validate("http://93.184.216.34:8080/"))
                .isInstanceOf(NonRetryableActionException.class);
    }

    @Test
    void blocksUserinfoFragmentAndNonHttpSchemes() {
        assertThatThrownBy(() -> guard.validate("https://user:pass@93.184.216.34/"))
                .isInstanceOf(NonRetryableActionException.class);
        assertThatThrownBy(() -> guard.validate("ftp://93.184.216.34/"))
                .isInstanceOf(NonRetryableActionException.class);
        assertThatThrownBy(() -> guard.validate("https://93.184.216.34/#frag"))
                .isInstanceOf(NonRetryableActionException.class);
    }

    @Test
    void allowsPublicIpLiteralOnAllowedPort() {
        SsrfGuard.ValidatedTarget target = guard.validate("https://93.184.216.34/path?q=1");

        assertThat(target.host()).isEqualTo("93.184.216.34");
        assertThat(target.port()).isEqualTo(443);
        assertThat(target.addresses()).isNotEmpty();
    }

    @Test
    void isBlockedAddressClassifiesRanges() throws Exception {
        assertThat(SsrfGuard.isBlockedAddress(InetAddress.getByName("127.0.0.1"))).isTrue();
        assertThat(SsrfGuard.isBlockedAddress(InetAddress.getByName("172.16.0.9"))).isTrue();
        assertThat(SsrfGuard.isBlockedAddress(InetAddress.getByName("8.8.8.8"))).isFalse();
        assertThat(SsrfGuard.isBlockedAddress(InetAddress.getByName("93.184.216.34"))).isFalse();
    }
}
