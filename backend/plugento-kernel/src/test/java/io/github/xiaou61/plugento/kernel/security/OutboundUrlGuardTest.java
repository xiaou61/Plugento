package io.github.xiaou61.plugento.kernel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OutboundUrlGuardTest {

    @Test
    @DisplayName("默认拒绝回环、私网、链路本地、CGNAT 与 IPv6 本地地址")
    void blocksPrivateAndLocalAddressesByDefault() {
        for (String url : new String[] {
                "http://127.0.0.1/hook",
                "http://10.0.0.8/hook",
                "http://172.16.0.1/hook",
                "http://192.168.1.10/hook",
                "http://169.254.169.254/latest/meta-data",
                "http://100.64.0.1/hook",
                "http://0.0.0.0/hook",
                "http://[::1]/hook",
                "http://[fd00::1]/hook",
                "http://[::ffff:127.0.0.1]/hook"}) {
            assertThatThrownBy(() -> OutboundUrlGuard.validate(url, false))
                    .as(url)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("不能指向回环、内网或链路本地地址");
        }
    }

    @Test
    @DisplayName("仅允许 http/https 且禁止 URL 内嵌用户信息，长度与空值校验")
    void validatesSchemeUserInfoAndLength() {
        assertThatThrownBy(() -> OutboundUrlGuard.validate("ftp://8.8.8.8/hook", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("仅支持 http/https");
        assertThatThrownBy(() -> OutboundUrlGuard.validate("http://user:pass@8.8.8.8/hook", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不能包含用户名或口令");
        assertThatThrownBy(() -> OutboundUrlGuard.validate("", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutboundUrlGuard.validate("http://8.8.8.8/" + "a".repeat(1000), false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("公网地址放行；allowPrivate=true 时允许内网与本机地址（测试/可信环境）")
    void allowsPublicAndOptionalPrivate() {
        assertThat(OutboundUrlGuard.validate("  https://8.8.8.8:8443/hook  ", false))
                .isEqualTo("https://8.8.8.8:8443/hook");
        assertThat(OutboundUrlGuard.validate("http://127.0.0.1:8080/hook", true))
                .isEqualTo("http://127.0.0.1:8080/hook");
        assertThat(OutboundUrlGuard.validate("http://10.0.0.8/hook", true)).isEqualTo("http://10.0.0.8/hook");
    }
}
