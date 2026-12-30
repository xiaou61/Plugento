package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OpenPlatformScopesTest {

    @Test
    @DisplayName("scope 规范化：默认最小 chat、去重小写、拒绝 admin 与未知 scope")
    void normalizeScopes() {
        assertThat(OpenPlatformScopes.normalizeScopes(null)).containsExactly("chat");
        assertThat(OpenPlatformScopes.normalizeScopes(List.of("", "  "))).containsExactly("chat");
        assertThat(OpenPlatformScopes.normalizeScopes(List.of("WORKFLOWS", "chat", "workflows")))
                .containsExactly("workflows", "chat");
        assertThatThrownBy(() -> OpenPlatformScopes.normalizeScopes(List.of("admin")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("不允许 admin");
        assertThatThrownBy(() -> OpenPlatformScopes.normalizeScopes(List.of("read")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("仅支持");
    }

    @Test
    @DisplayName("路径 scope 映射：chat/sessions/workflows/knowledge 各自授权，管理端与未知路径默认拒绝")
    void pathAuthorization() {
        assertThat(OpenPlatformScopes.allows(List.of("chat"), "/api/v1/agents")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("chat"), "/api/v1/sessions/12/runs")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("chat"), "/api/v1/runs/9/events")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("chat"), "/api/v1/admin/settings")).isFalse();
        assertThat(OpenPlatformScopes.allows(List.of("chat"), "/api/v1/admin/oauth-clients")).isFalse();
        assertThat(OpenPlatformScopes.allows(List.of("chat"), "/api/v1/pats")).isFalse();
        assertThat(OpenPlatformScopes.allows(List.of("sessions"), "/api/v1/sessions/1")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("sessions"), "/api/v1/runs/1")).isFalse();
        assertThat(OpenPlatformScopes.allows(List.of("sessions"), "/api/v1/agents")).isFalse();
        assertThat(OpenPlatformScopes.allows(List.of("workflows"), "/api/v1/admin/workflows")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("workflows"), "/api/v1/admin/workflows/3/dry-run")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("workflows"), "/api/v1/admin/workflow-runs/2")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("workflows"), "/api/v1/workflow-approvals/pending")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("workflows"), "/api/v1/admin/settings")).isFalse();
        assertThat(OpenPlatformScopes.allows(List.of("knowledge"), "/api/v1/knowledge/bases")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("knowledge"), "/api/v1/admin/knowledge-bases/kb/doc")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("knowledge"), "/api/v1/agents")).isFalse();
        assertThat(OpenPlatformScopes.allows(List.of(), "/api/v1/auth/me")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of(), "/api/v1/capabilities")).isTrue();
        assertThat(OpenPlatformScopes.allows(List.of("chat"), "/api/v1/unknown")).isFalse();
        assertThat(OpenPlatformScopes.requiredLabel("/api/v1/admin/oauth-clients")).isEqualTo("admin");
        assertThat(OpenPlatformScopes.requiredLabel("/api/v1/sessions")).isEqualTo("chat 或 sessions");
    }

    @Test
    @DisplayName("请求 scope 收窄：空取客户端范围、越界与非法 scope 抛 400")
    void narrowScopes() {
        List<String> client = List.of("chat", "knowledge");
        assertThat(OpenPlatformScopes.narrowScopes(client, List.of())).containsExactly("chat", "knowledge");
        assertThat(OpenPlatformScopes.narrowScopes(client, List.of("knowledge"))).containsExactly("knowledge");
        assertThatThrownBy(() -> OpenPlatformScopes.narrowScopes(client, List.of("workflows")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("超出客户端允许范围");
        assertThatThrownBy(() -> OpenPlatformScopes.narrowScopes(client, List.of("admin")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("scope JSON 解析：损坏/未知回退最小 chat")
    void parseScopesJson() {
        assertThat(OpenPlatformScopes.parseScopesJson("[\"chat\",\"workflows\"]"))
                .containsExactly("chat", "workflows");
        assertThat(OpenPlatformScopes.parseScopesJson("[\"admin\"]")).containsExactly("chat");
        assertThat(OpenPlatformScopes.parseScopesJson("not-json")).containsExactly("chat");
        assertThat(OpenPlatformScopes.parseScopesJson(null)).containsExactly("chat");
        assertThat(OpenPlatformScopes.parseScopeText("chat, knowledge  workflows")).containsExactly(
                "chat", "knowledge", "workflows");
    }
}
