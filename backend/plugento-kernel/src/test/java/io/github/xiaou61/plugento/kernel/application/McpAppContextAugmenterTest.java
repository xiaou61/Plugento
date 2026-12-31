package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.kernel.api.context.ContextAugmenter;
import io.github.xiaou61.plugento.kernel.persistence.McpUiContextMapper;
import io.github.xiaou61.plugento.kernel.persistence.McpUiContextRow;
import io.github.xiaou61.plugento.kernel.persistence.McpUiResourceMapper;
import io.github.xiaou61.plugento.kernel.persistence.McpUiResourceRow;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpAppContextAugmenterTest {

    private final McpUiContextMapper contextMapper = mock(McpUiContextMapper.class);
    private final McpUiResourceMapper resourceMapper = mock(McpUiResourceMapper.class);
    private final McpAppContextAugmenter augmenter = new McpAppContextAugmenter(contextMapper, resourceMapper);

    private static McpUiContextRow context(long widgetId, String server, String uri, String json) {
        McpUiContextRow row = new McpUiContextRow();
        row.widgetId = widgetId;
        row.sessionId = 8L;
        row.serverRef = server;
        row.resourceUri = uri;
        row.contextJson = json;
        return row;
    }

    private static ContextAugmenter.ContextRequest request() {
        return new ContextAugmenter.ContextRequest(1L, 2L, 8L, 9L, null, "hi", null, List.of());
    }

    @Test
    @DisplayName("把未禁用的界面上下文注入提示词块并显式标注不可信数据")
    void injectsEnabledContextsAsUntrustedBlock() {
        when(contextMapper.listBySession(8L)).thenReturn(List.of(
                context(11L, "srv", "ui://srv/a.html", "{\"region\":\"east\"}"),
                context(12L, "srv", "ui://srv/b.html", "{\"secret\":\"x\"}")));
        McpUiResourceRow enabled = new McpUiResourceRow();
        enabled.enabled = true;
        McpUiResourceRow disabled = new McpUiResourceRow();
        disabled.enabled = false;
        when(resourceMapper.findByRefAndUri("srv", "ui://srv/a.html")).thenReturn(Optional.of(enabled));
        when(resourceMapper.findByRefAndUri("srv", "ui://srv/b.html")).thenReturn(Optional.of(disabled));

        ContextAugmenter.ContextAugmentation result = augmenter.augment(request());

        assertThat(result.promptBlock()).contains("不可信数据").contains("界面#11").contains("east");
        assertThat(result.promptBlock()).doesNotContain("界面#12").doesNotContain("secret");
        assertThat(result.attributes()).containsEntry("mcpAppContexts", 1);
    }

    @Test
    @DisplayName("无上下文时返回空增强；超长上下文截断且条数/总量封顶")
    void capsContextsAndHandlesEmpty() {
        when(contextMapper.listBySession(8L)).thenReturn(List.of());
        assertThat(augmenter.augment(request()).promptBlock()).isEmpty();

        String big = "x".repeat(5000);
        when(contextMapper.listBySession(8L)).thenReturn(List.of(
                context(1L, "", "", big), context(2L, "", "", big), context(3L, "", "", big),
                context(4L, "", "", big), context(5L, "", "", big), context(6L, "", "", big)));
        ContextAugmenter.ContextAugmentation result = augmenter.augment(request());
        assertThat(result.promptBlock().length()).isLessThan(4200);
        assertThat(result.attributes()).containsEntry("mcpAppContexts", 4);
    }
}
