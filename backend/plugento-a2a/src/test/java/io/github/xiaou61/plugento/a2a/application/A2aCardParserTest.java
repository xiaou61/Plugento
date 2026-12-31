package io.github.xiaou61.plugento.a2a.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class A2aCardParserTest {

    private static Map<String, Object> baseCard() {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("name", "Remote Agent");
        card.put("description", "remote desc");
        card.put("version", "2.1.0");
        card.put("supportedInterfaces", List.of(
                Map.of("url", "https://remote.test/grpc", "protocolBinding", "GRPC", "protocolVersion", "1.0"),
                Map.of("url", "https://remote.test/a2a", "protocolBinding", "HTTP+JSON", "protocolVersion", "1.0",
                        "tenant", "t-1")));
        card.put("capabilities", Map.of("streaming", true));
        card.put("skills", List.of(Map.of("id", "echo", "name", "Echo", "description", "d",
                "tags", List.of("t1"), "examples", List.of("hi"))));
        return card;
    }

    @Test
    @DisplayName("解析 Agent Card：选择 HTTP+JSON 1.0 接口并提取 tenant/skills/能力")
    void parsesHttpJsonInterface() {
        A2aCardParser.ParsedCard parsed = A2aCardParser.parse(baseCard(), "{\"raw\":true}");
        assertThat(parsed.name()).isEqualTo("Remote Agent");
        assertThat(parsed.description()).isEqualTo("remote desc");
        assertThat(parsed.protocolBinding()).isEqualTo("HTTP+JSON");
        assertThat(parsed.protocolVersion()).isEqualTo("1.0");
        assertThat(parsed.endpointUrl()).isEqualTo("https://remote.test/a2a");
        assertThat(parsed.tenant()).isEqualTo("t-1");
        assertThat(parsed.version()).isEqualTo("2.1.0");
        assertThat(parsed.streaming()).isTrue();
        assertThat(parsed.skills()).hasSize(1);
        assertThat(parsed.skills().get(0).id()).isEqualTo("echo");
        assertThat(parsed.skills().get(0).tags()).containsExactly("t1");
    }

    @Test
    @DisplayName("拒绝：缺 name、无 HTTP+JSON 接口、协议版本非 1.0、缺 url")
    void rejectsInvalidCards() {
        Map<String, Object> noName = baseCard();
        noName.remove("name");
        assertThatThrownBy(() -> A2aCardParser.parse(noName, "{}")).hasMessageContaining("缺少 name");

        Map<String, Object> grpcOnly = new LinkedHashMap<>(baseCard());
        grpcOnly.put("supportedInterfaces", List.of(
                Map.of("url", "https://remote.test/grpc", "protocolBinding", "GRPC", "protocolVersion", "1.0")));
        assertThatThrownBy(() -> A2aCardParser.parse(grpcOnly, "{}")).hasMessageContaining("未声明 HTTP+JSON");

        Map<String, Object> oldVersion = new LinkedHashMap<>(baseCard());
        oldVersion.put("supportedInterfaces", List.of(
                Map.of("url", "https://remote.test/a2a", "protocolBinding", "HTTP+JSON", "protocolVersion", "0.3")));
        assertThatThrownBy(() -> A2aCardParser.parse(oldVersion, "{}")).hasMessageContaining("1.0");

        Map<String, Object> noUrl = new LinkedHashMap<>(baseCard());
        noUrl.put("supportedInterfaces", List.of(
                Map.of("protocolBinding", "HTTP+JSON", "protocolVersion", "1.0")));
        assertThatThrownBy(() -> A2aCardParser.parse(noUrl, "{}")).hasMessageContaining("缺少 url");
    }
}
