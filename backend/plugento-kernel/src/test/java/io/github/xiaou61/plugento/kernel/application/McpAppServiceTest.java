package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpAppApi;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayClient;
import io.github.xiaou61.plugento.kernel.api.mcp.McpResourceContent;
import io.github.xiaou61.plugento.kernel.api.mcp.McpToolDefinition;
import io.github.xiaou61.plugento.kernel.api.tool.ToolGateway;
import io.github.xiaou61.plugento.kernel.api.widget.WidgetApi;
import io.github.xiaou61.plugento.kernel.event.SessionEventHub;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetMapper;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetRow;
import io.github.xiaou61.plugento.kernel.persistence.McpUiContextMapper;
import io.github.xiaou61.plugento.kernel.persistence.McpUiContextRow;
import io.github.xiaou61.plugento.kernel.persistence.McpUiResourceMapper;
import io.github.xiaou61.plugento.kernel.persistence.McpUiResourceRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionRow;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

class McpAppServiceTest {

    private static final String SERVER = "demo-mcp";
    private static final String URI = "ui://demo/dashboard.html";

    private final McpUiResourceMapper resourceMapper = mock(McpUiResourceMapper.class);
    private final McpUiContextMapper contextMapper = mock(McpUiContextMapper.class);
    private final HtmlWidgetMapper widgetMapper = mock(HtmlWidgetMapper.class);
    private final SessionEventMapper sessionEventMapper = mock(SessionEventMapper.class);
    private final SessionAccess sessionAccess = mock(SessionAccess.class);
    private final ToolGateway toolGateway = mock(ToolGateway.class);
    private final McpGatewayClient gatewayClient = mock(McpGatewayClient.class);
    private final AtomicLong ids = new AtomicLong(100);
    private McpAppService service;

    @BeforeEach
    void setUp() {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("mcpGatewayClient", gatewayClient);
        ObjectProvider<McpGatewayClient> provider = factory.getBeanProvider(McpGatewayClient.class);
        when(widgetMapper.insert(any(HtmlWidgetRow.class))).thenAnswer(inv -> {
            HtmlWidgetRow row = inv.getArgument(0);
            row.id = ids.incrementAndGet();
            return 1;
        });
        when(sessionEventMapper.insert(any(SessionEventRow.class))).thenAnswer(inv -> {
            SessionEventRow row = inv.getArgument(0);
            row.id = ids.incrementAndGet();
            return 1;
        });
        when(resourceMapper.insert(any(McpUiResourceRow.class))).thenAnswer(inv -> {
            McpUiResourceRow row = inv.getArgument(0);
            row.id = ids.incrementAndGet();
            return 1;
        });
        service = new McpAppService(resourceMapper, contextMapper, widgetMapper, sessionEventMapper,
                mock(SessionEventHub.class), sessionAccess, provider, toolGateway);
    }

    private McpUiResourceRow resource(boolean enabled) {
        McpUiResourceRow row = new McpUiResourceRow();
        row.id = 5L;
        row.serverRef = SERVER;
        row.resourceUri = URI;
        row.name = "demo/dashboard.html";
        row.mimeType = "text/html;profile=mcp-app";
        row.html = "<html><body><h1>demo</h1></body></html>";
        row.sha256 = "abc";
        row.sizeBytes = 30L;
        row.enabled = enabled;
        return row;
    }

    private HtmlWidgetRow mcpWidget() {
        HtmlWidgetRow row = new HtmlWidgetRow();
        row.id = 77L;
        row.workspaceId = 1L;
        row.sessionId = 8L;
        row.name = "MCP App · dashboard";
        row.version = 1;
        row.kind = WidgetApi.KIND_MCP_APP;
        row.sourceRef = SERVER;
        row.sourceUri = URI;
        row.payloadJson = "{\"extensionId\":\"demo\",\"serverRef\":\"" + SERVER + "\",\"resourceUri\":\"" + URI + "\"}";
        return row;
    }

    @Test
    @DisplayName("工具调用成功且声明 ui:// 资源：拉取资源入缓存、生成 MCP_APP 产物并广播 HTML_WIDGET 事件")
    void createsMcpAppWidgetFromToolCall() {
        when(resourceMapper.findByRefAndUri(SERVER, URI)).thenReturn(Optional.empty());
        when(gatewayClient.readResource(SERVER, URI, 1L))
                .thenReturn(new McpResourceContent(URI, "text/html;profile=mcp-app", "<h1>demo</h1>"));
        when(widgetMapper.maxVersion(8L, "MCP App · dashboard")).thenReturn(0);

        WidgetApi.HtmlWidgetView view = service.createWidgetFromToolCall("demo", SERVER, URI, "dashboard", "call-1",
                1L, 8L, 9L, 2L, "总览", "{\"total\":3}", false);

        assertThat(view).isNotNull();
        assertThat(view.kind()).isEqualTo(WidgetApi.KIND_MCP_APP);
        assertThat(view.sourceUri()).isEqualTo(URI);
        ArgumentCaptor<McpUiResourceRow> resourceCaptor = ArgumentCaptor.forClass(McpUiResourceRow.class);
        verify(resourceMapper).insert(resourceCaptor.capture());
        assertThat(resourceCaptor.getValue().enabled).isTrue();
        assertThat(resourceCaptor.getValue().sha256).isNotBlank();

        ArgumentCaptor<HtmlWidgetRow> widgetCaptor = ArgumentCaptor.forClass(HtmlWidgetRow.class);
        verify(widgetMapper).insert(widgetCaptor.capture());
        HtmlWidgetRow inserted = widgetCaptor.getValue();
        assertThat(inserted.kind).isEqualTo(WidgetApi.KIND_MCP_APP);
        assertThat(inserted.html).contains("<h1>demo</h1>");
        assertThat(inserted.sourceRef).isEqualTo(SERVER);
        assertThat(inserted.payloadJson).contains("\"structuredContent\":{\"total\":3}").contains("\"toolCallId\":\"call-1\"");

        verify(sessionEventMapper).insert(any(SessionEventRow.class));
    }

    @Test
    @DisplayName("资源被管理员禁用 / 非 ui:// / 工具错误时不生成产物")
    void skipsWidgetWhenDisabledOrInvalid() {
        McpUiResourceRow disabled = resource(false);
        when(resourceMapper.findByRefAndUri(SERVER, URI)).thenReturn(Optional.of(disabled));
        assertThat(service.createWidgetFromToolCall("demo", SERVER, URI, "dashboard", "call-1",
                1L, 8L, 9L, 2L, "x", null, false)).isNull();
        verify(widgetMapper, never()).insert(any(HtmlWidgetRow.class));

        assertThat(service.createWidgetFromToolCall("demo", SERVER, "https://evil/x.html", "dashboard", "call-1",
                1L, 8L, 9L, 2L, "x", null, false)).isNull();
        assertThat(service.createWidgetFromToolCall("demo", SERVER, URI, "dashboard", "call-1",
                1L, 8L, 9L, 2L, "x", null, true)).isNull();
    }

    @Test
    @DisplayName("UI 发起的工具调用：需确认策略时返回 CONFIRMATION_REQUIRED，确认后返回结果；资源禁用时拒绝")
    void callWidgetToolGoesThroughToolGateway() {
        SessionRow session = new SessionRow();
        session.id = 8L;
        when(sessionAccess.require(1L, 2L, 8L, SessionRole.PARTICIPANT))
                .thenReturn(new SessionAccess.Access(session, SessionRole.OWNER));
        when(widgetMapper.findById(77L)).thenReturn(Optional.of(mcpWidget()));
        when(resourceMapper.findByRefAndUri(SERVER, URI)).thenReturn(Optional.of(resource(true)));
        when(toolGateway.invokeUiTool(eq(1L), eq(8L), eq(2L), any(ToolCall.class), eq(false)))
                .thenReturn(new ToolGateway.UiToolOutcome(true, new ToolResult("id", "", false, List.of())));
        when(toolGateway.invokeUiTool(eq(1L), eq(8L), eq(2L), any(ToolCall.class), eq(true)))
                .thenReturn(new ToolGateway.UiToolOutcome(false, new ToolResult("id", "已刷新 3 行", false, List.of())));

        McpAppApi.UiToolCallResult pending = service.callWidgetTool(1L, 2L, 77L, "refresh", "{\"a\":1}", false);
        assertThat(pending.status()).isEqualTo("CONFIRMATION_REQUIRED");
        ArgumentCaptor<ToolCall> callCaptor = ArgumentCaptor.forClass(ToolCall.class);
        verify(toolGateway).invokeUiTool(eq(1L), eq(8L), eq(2L), callCaptor.capture(), eq(false));
        assertThat(callCaptor.getValue().name()).isEqualTo("demo__refresh");
        assertThat(callCaptor.getValue().argumentsJson()).isEqualTo("{\"a\":1}");

        McpAppApi.UiToolCallResult done = service.callWidgetTool(1L, 2L, 77L, "refresh", "{\"a\":1}", true);
        assertThat(done.status()).isEqualTo("OK");
        assertThat(done.content()).isEqualTo("已刷新 3 行");
        assertThat(done.isError()).isFalse();

        when(resourceMapper.findByRefAndUri(SERVER, URI)).thenReturn(Optional.of(resource(false)));
        assertThatThrownBy(() -> service.callWidgetTool(1L, 2L, 77L, "refresh", "{}", true))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("禁用");
    }

    @Test
    @DisplayName("updateModelContext 落库并按 widget 覆盖；刷新 UI 资源去重发现并缓存")
    void contextAndRefresh() {
        SessionRow session = new SessionRow();
        session.id = 8L;
        when(sessionAccess.require(1L, 2L, 8L, SessionRole.PARTICIPANT))
                .thenReturn(new SessionAccess.Access(session, SessionRole.OWNER));
        when(widgetMapper.findById(77L)).thenReturn(Optional.of(mcpWidget()));
        when(resourceMapper.findByRefAndUri(SERVER, URI)).thenReturn(Optional.of(resource(true)));
        when(contextMapper.findByWidgetId(77L)).thenReturn(Optional.empty());

        service.updateWidgetContext(1L, 2L, 77L, "{\"region\":\"east\"}", null);

        ArgumentCaptor<McpUiContextRow> contextCaptor = ArgumentCaptor.forClass(McpUiContextRow.class);
        verify(contextMapper).insert(contextCaptor.capture());
        McpUiContextRow row = contextCaptor.getValue();
        assertThat(row.widgetId).isEqualTo(77L);
        assertThat(row.sessionId).isEqualTo(8L);
        assertThat(row.resourceUri).isEqualTo(URI);
        assertThat(row.contextJson).contains("east");

        when(gatewayClient.listTools(SERVER, 1L)).thenReturn(List.of(
                new McpToolDefinition("dashboard", "看板", "{}", true, false, URI),
                new McpToolDefinition("other", "同资源", "{}", true, false, URI),
                new McpToolDefinition("plain", "无界面", "{}", true, false, null)));
        when(resourceMapper.findByRefAndUri(SERVER, URI)).thenReturn(Optional.empty());
        when(gatewayClient.readResource(SERVER, URI, 1L))
                .thenReturn(new McpResourceContent(URI, "text/html", "<h1>x</h1>"));
        McpAppApi.RefreshResult result = service.refreshUiResources(SERVER, 1L, 2L);
        assertThat(result.discovered()).isEqualTo(1);
        assertThat(result.fetched()).isEqualTo(1);
        assertThat(result.errors()).isEmpty();
        verify(resourceMapper).insert(any(McpUiResourceRow.class));
    }
}
