package io.github.xiaou61.plugento.kernel.tool;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.tool.ToolMockApi.MockConfig;
import io.github.xiaou61.plugento.kernel.api.tool.ToolMockApi.MockHttpResponse;
import io.github.xiaou61.plugento.kernel.api.tool.ToolMockApi.MockResponse;
import io.github.xiaou61.plugento.kernel.api.tool.ToolMockApi.MockTool;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolMockRegistryTest {

    @Test
    @DisplayName("按会话隔离 mock 工具与 HTTP 响应，响应按调用次数轮转")
    void sessionScopedMocks() {
        ToolMockRegistry registry = new ToolMockRegistry();
        MockConfig config = new MockConfig(
                List.of(new MockTool("query_order", "查订单", "{\"type\":\"object\"}", true,
                        List.of(new MockResponse("已发货", false), new MockResponse("余额不足", true)))),
                List.of(new MockHttpResponse("/orders/", 200, "{\"ok\":true}")));
        registry.registerSession(7L, config);

        assertThat(registry.descriptors(7L)).extracting(d -> d.name())
                .containsExactly("query_order", "http_request");
        assertThat(registry.descriptors(8L)).isEmpty();

        ToolResult first = registry.tryInvoke(7L, new ToolCall("c1", "query_order", "{}"));
        assertThat(first.content()).isEqualTo("已发货");
        assertThat(first.error()).isFalse();
        ToolResult second = registry.tryInvoke(7L, new ToolCall("c2", "query_order", "{}"));
        assertThat(second.content()).isEqualTo("余额不足");
        assertThat(second.error()).isTrue();
        assertThat(registry.tryInvoke(7L, new ToolCall("c3", "query_order", "{}")).content()).isEqualTo("余额不足");

        ToolResult http = registry.tryInvoke(7L, new ToolCall("h1", "http_request", "{\"url\":\"https://x/orders/1\"}"));
        assertThat(http.error()).isFalse();
        assertThat(http.content()).contains("HTTP 200").contains("ok");
        ToolResult notFound = registry.tryInvoke(7L, new ToolCall("h2", "http_request", "{\"url\":\"https://x/other\"}"));
        assertThat(notFound.error()).isTrue();
        assertThat(notFound.content()).contains("HTTP 404");

        assertThat(registry.tryInvoke(8L, new ToolCall("c4", "query_order", "{}"))).isNull();
        registry.clearSession(7L);
        assertThat(registry.tryInvoke(7L, new ToolCall("c5", "query_order", "{}"))).isNull();
    }

}
