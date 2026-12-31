package io.github.xiaou61.plugento.a2a.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class A2aJsonTest {

    @Test
    @DisplayName("规范化：键按字典序、无空白、省略 null、顶层忽略 signatures")
    void canonicalJson() {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("version", "1.0.0");
        card.put("name", "Demo");
        card.put("signatures", List.of(Map.of("protected", "x", "signature", "y")));
        card.put("nullable", null);
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("z", 1);
        nested.put("a", List.of("x", true));
        card.put("nested", nested);
        assertThat(A2aJson.canonical(card))
                .isEqualTo("{\"name\":\"Demo\",\"nested\":{\"a\":[\"x\",true],\"z\":1},\"version\":\"1.0.0\"}");
    }

    @Test
    @DisplayName("字符串转义与 base64url 往返")
    void stringEscapeAndBase64() {
        assertThat(A2aJson.canonical(Map.of("text", "a\"b\\c\nd\u0001")))
                .isEqualTo("{\"text\":\"a\\\"b\\\\c\\nd\\u0001\"}");
        byte[] raw = "agent-card".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String encoded = A2aJson.base64Url(raw);
        assertThat(encoded).doesNotContain("=", "+", "/");
        assertThat(A2aJson.decodeBase64UrlToString(encoded)).isEqualTo("agent-card");
    }

    @Test
    @DisplayName("取值辅助：宽松布尔/整数与 withoutNulls")
    void accessors() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("flag", "true");
        map.put("count", "12");
        map.put("empty", null);
        assertThat(A2aJson.bool(map, "flag")).isTrue();
        assertThat(A2aJson.longValue(map, "count")).isEqualTo(12L);
        assertThat(A2aJson.intValue("7")).isEqualTo(7);
        assertThat(A2aJson.withoutNulls(map)).containsKeys("flag", "count").doesNotContainKey("empty");
    }
}
