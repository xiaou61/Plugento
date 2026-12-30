package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AppPackageSigningServiceTest {

    private final AppPackageSigningService service =
            new AppPackageSigningService(new OpenPlatformProperties("unit-test-signing-key"));

    @Test
    @DisplayName("规范化 JSON：键顺序无关、忽略签名字段、数组保序、值正确转义")
    void canonicalJson() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("b", 1);
        first.put("a", Map.of("y", List.of(1, 2), "x", "中文\"quote"));
        first.put("signature", "ignored");
        first.put("signatureAlg", "HMAC-SHA256");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("a", new LinkedHashMap<>(Map.of("x", "中文\"quote", "y", List.of(1, 2))));
        second.put("b", 1);
        String canonical = service.canonicalJson(first);
        assertThat(canonical).isEqualTo(service.canonicalJson(second));
        assertThat(canonical).startsWith("{\"a\":{\"x\":\"中文\\\"quote\",\"y\":[1,2]},\"b\":1");
        assertThat(canonical).doesNotContain("signature");
    }

    @Test
    @DisplayName("HMAC-SHA256 签名：正确值校验通过、篡改/错误算法/缺签名拒绝")
    void signAndVerify() {
        Map<String, Object> pkg = new LinkedHashMap<>();
        pkg.put("format", "plugento.app-package");
        pkg.put("version", 1);
        pkg.put("agent", Map.of("name", "演示 Agent", "skillKeys", List.of("a", "b")));
        String signature = service.sign(pkg);
        assertThat(signature).hasSize(64).matches("[0-9a-f]{64}");

        Map<String, Object> signed = new LinkedHashMap<>(pkg);
        signed.put("signature", signature);
        signed.put("signatureAlg", "HMAC-SHA256");
        assertThat(service.verify(signed, "HMAC-SHA256", signature)).isTrue();
        assertThat(service.verify(signed, "hmac-sha256", signature.toUpperCase())).isTrue();

        Map<String, Object> tampered = new LinkedHashMap<>(signed);
        tampered.put("agent", Map.of("name", "被篡改的 Agent", "skillKeys", List.of("a", "b")));
        assertThat(service.verify(tampered, "HMAC-SHA256", signature)).isFalse();
        assertThat(service.verify(signed, "SHA-256", signature)).isFalse();
        assertThat(service.verify(signed, "HMAC-SHA256", "deadbeef")).isFalse();
        assertThat(service.verify(signed, "HMAC-SHA256", null)).isFalse();
    }

    @Test
    @DisplayName("未配置签名密钥时不签名")
    void unconfigured() {
        AppPackageSigningService unconfigured =
                new AppPackageSigningService(new OpenPlatformProperties("  "));
        assertThat(unconfigured.configured()).isFalse();
        assertThat(unconfigured.verify(Map.of("a", 1), "HMAC-SHA256", "abc")).isFalse();
        assertThatThrownBy(() -> unconfigured.sign(Map.of("a", 1)))
                .isInstanceOf(IllegalStateException.class);
    }
}
