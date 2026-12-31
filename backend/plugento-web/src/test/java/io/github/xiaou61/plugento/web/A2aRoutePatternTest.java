package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/** A2A HTTP+JSON 端点路径模板守卫：/tasks/{id} 与 /tasks/{id}:cancel / :subscribe 可区分（ADR-0099）。 */
class A2aRoutePatternTest {

    private final PathPatternParser parser = new PathPatternParser();

    @Test
    @DisplayName("任务详情与 :cancel/:subscribe 动作路径互不冲突且能提取 id")
    void taskActionPaths() {
        PathPattern detail = parser.parse("/api/v1/a2a/tasks/{id:[^:]+}");
        PathPattern cancel = parser.parse("/api/v1/a2a/tasks/{id:[^:]+}:cancel");
        PathPattern subscribe = parser.parse("/api/v1/a2a/tasks/{id:[^:]+}:subscribe");

        PathContainer plain = PathContainer.parsePath("/api/v1/a2a/tasks/task-123");
        PathContainer cancelPath = PathContainer.parsePath("/api/v1/a2a/tasks/task-123:cancel");
        PathContainer subscribePath = PathContainer.parsePath("/api/v1/a2a/tasks/task-123:subscribe");

        assertThat(detail.matches(plain)).isTrue();
        assertThat(detail.matches(cancelPath)).isFalse();
        assertThat(cancel.matches(plain)).isFalse();
        assertThat(cancel.matches(cancelPath)).isTrue();
        assertThat(subscribe.matches(subscribePath)).isTrue();
        assertThat(subscribe.matches(cancelPath)).isFalse();
        assertThat(cancel.matchAndExtract(cancelPath).getUriVariables().get("id").toString()).isEqualTo("task-123");
        assertThat(subscribe.matchAndExtract(subscribePath).getUriVariables().get("id").toString())
                .isEqualTo("task-123");
    }

    @Test
    @DisplayName("message:send / message:stream 与公开卡片路径可匹配")
    void messagePaths() {
        assertThat(parser.parse("/api/v1/a2a/message:send")
                .matches(PathContainer.parsePath("/api/v1/a2a/message:send"))).isTrue();
        assertThat(parser.parse("/api/v1/a2a/message:stream")
                .matches(PathContainer.parsePath("/api/v1/a2a/message:stream"))).isTrue();
        assertThat(parser.parse("/api/v1/a2a/agent-cards/{targetKey}")
                .matches(PathContainer.parsePath("/api/v1/a2a/agent-cards/agent-12"))).isTrue();
        assertThat(parser.parse("/.well-known/agent-card.json")
                .matches(PathContainer.parsePath("/.well-known/agent-card.json"))).isTrue();
    }
}
