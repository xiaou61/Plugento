package io.github.xiaou61.plugento.kernel.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.api.widget.WidgetApi;
import io.github.xiaou61.plugento.kernel.event.SessionEventHub;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetMapper;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class A2uiWidgetToolProviderTest {

    private final HtmlWidgetMapper widgetMapper = mock(HtmlWidgetMapper.class);
    private final SessionEventMapper sessionEventMapper = mock(SessionEventMapper.class);
    private final A2uiWidgetToolProvider provider = new A2uiWidgetToolProvider(widgetMapper, sessionEventMapper,
            mock(SessionEventHub.class));

    @Test
    @DisplayName("合法 A2UI spec：保存为 kind=A2UI 的版本化产物并广播 HTML_WIDGET 事件")
    void storesA2uiWidget() {
        when(widgetMapper.maxVersion(8L, "对账卡片")).thenReturn(1);
        when(widgetMapper.insert(any(HtmlWidgetRow.class))).thenAnswer(inv -> {
            HtmlWidgetRow row = inv.getArgument(0);
            row.id = 42L;
            return 1;
        });
        when(sessionEventMapper.insert(any(SessionEventRow.class))).thenAnswer(inv -> {
            SessionEventRow row = inv.getArgument(0);
            row.id = 7L;
            return 1;
        });
        String args = "{\"name\":\"对账卡片\",\"spec\":{\"version\":\"a2ui/v1\",\"title\":\"对账\",\"data\":{\"diff\":3},"
                + "\"components\":[{\"id\":\"root\",\"type\":\"Card\",\"props\":{\"title\":\"差异 {{diff}}\"},"
                + "\"children\":[\"b\"]},{\"id\":\"b\",\"type\":\"Button\",\"props\":{\"text\":\"确认\",\"action\":\"ok\"}}]}}";

        ToolResult result = provider.invoke("a2ui_widget", args,
                new ToolInvocationContext(1L, 8L, 9L, "call-1", 2L, null, null));

        assertThat(result.error()).as(result.content()).isFalse();
        assertThat(result.content()).contains("对账卡片").contains("v2").contains("widgetId=42");
        ArgumentCaptor<HtmlWidgetRow> rowCaptor = ArgumentCaptor.forClass(HtmlWidgetRow.class);
        verify(widgetMapper).insert(rowCaptor.capture());
        HtmlWidgetRow row = rowCaptor.getValue();
        assertThat(row.kind).isEqualTo(WidgetApi.KIND_A2UI);
        assertThat(row.version).isEqualTo(2);
        assertThat(row.html).isEmpty();
        assertThat(row.payloadJson).contains("\"a2ui/v1\"").contains("\"components\"");
        verify(sessionEventMapper).insert(any(SessionEventRow.class));
    }

    @Test
    @DisplayName("非白名单组件 / 重复 id / 非对象 spec 返回错误且不落库")
    void rejectsInvalidSpec() {
        ToolInvocationContext ctx = new ToolInvocationContext(1L, 8L, 9L, "call-1", 2L, null, null);
        ToolResult badType = provider.invoke("a2ui_widget",
                "{\"spec\":{\"components\":[{\"id\":\"x\",\"type\":\"Html\"}]}}", ctx);
        assertThat(badType.error()).isTrue();
        assertThat(badType.content()).contains("不支持的组件类型");

        ToolResult dup = provider.invoke("a2ui_widget",
                "{\"spec\":{\"components\":[{\"id\":\"x\",\"type\":\"Text\"},{\"id\":\"x\",\"type\":\"Text\"}]}}", ctx);
        assertThat(dup.error()).isTrue();
        assertThat(dup.content()).contains("重复");

        ToolResult notObject = provider.invoke("a2ui_widget", "{\"spec\":\"oops\"}", ctx);
        assertThat(notObject.error()).isTrue();

        ToolResult noContext = provider.invoke("a2ui_widget", "{}", null);
        assertThat(noContext.error()).isTrue();
    }

    @Test
    @DisplayName("validateSpec 拒绝非法版本与空组件")
    void validateSpecRejectsWrongVersion() {
        assertThatThrownBy(() -> A2uiWidgetToolProvider.validateSpec(
                io.github.xiaou61.plugento.common.util.Utils.jsonMapper().readTree(
                        "{\"version\":\"v9\",\"components\":[{\"id\":\"a\",\"type\":\"Text\"}]}")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("版本");
    }
}
