package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.SessionEventView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * MCP Apps 交互界面服务（ADR-0101）：ui:// 资源按不可信内容处理——拉取后缓存到 mcp_ui_resources 供管理端审查/禁用，
 * 工具调用后把资源 HTML 快照为 kind=MCP_APP 的交互产物（复用交互产物沙箱 iframe 渲染）；
 * UI 发起的工具调用经 ToolGateway（确认策略、输出护栏、不可信边界），模型上下文经 updateModelContext 落库。
 */
@Service
public class McpAppService implements McpAppApi {

    private static final Logger log = LoggerFactory.getLogger(McpAppService.class);
    static final String MCP_APP_SCHEME = "ui://";
    static final int MAX_URI_CHARS = 400;
    static final int MAX_SERVER_REF_CHARS = 120;
    static final int MAX_RESOURCE_CHARS = 512 * 1024;
    static final int MAX_WIDGET_PAYLOAD_CHARS = 200_000;
    static final int MAX_TOOL_ARGS_CHARS = 64 * 1024;
    static final int MAX_CONTEXT_CHARS = 16_000;

    private final McpUiResourceMapper resourceMapper;
    private final McpUiContextMapper contextMapper;
    private final HtmlWidgetMapper widgetMapper;
    private final SessionEventMapper sessionEventMapper;
    private final SessionEventHub sessionEventHub;
    private final SessionAccess sessionAccess;
    private final ObjectProvider<McpGatewayClient> gatewayClientProvider;
    private final ToolGateway toolGateway;

    public McpAppService(McpUiResourceMapper resourceMapper, McpUiContextMapper contextMapper,
            HtmlWidgetMapper widgetMapper, SessionEventMapper sessionEventMapper, SessionEventHub sessionEventHub,
            SessionAccess sessionAccess, ObjectProvider<McpGatewayClient> gatewayClientProvider,
            ToolGateway toolGateway) {
        this.resourceMapper = resourceMapper;
        this.contextMapper = contextMapper;
        this.widgetMapper = widgetMapper;
        this.sessionEventMapper = sessionEventMapper;
        this.sessionEventHub = sessionEventHub;
        this.sessionAccess = sessionAccess;
        this.gatewayClientProvider = gatewayClientProvider;
        this.toolGateway = toolGateway;
    }

    // ---------------------------------------------------------------- 工具调用后生成 MCP App 产物

    /**
     * 工具调用成功且工具声明了 _meta.ui.resourceUri 时，把 ui:// 资源快照成 kind=MCP_APP 的交互产物；
     * 资源被管理员禁用或网关不可用时返回 null（不影响工具调用本身）。
     */
    public WidgetApi.HtmlWidgetView createWidgetFromToolCall(String extensionId, String serverRef, String resourceUri,
            String localToolName, String toolCallId, long workspaceId, long sessionId, long runId, Long userId,
            String content, String structuredContentJson, boolean isError) {
        if (isError || resourceUri == null || resourceUri.isBlank() || !validResourceUri(resourceUri)) {
            return null;
        }
        try {
            McpUiResourceRow resource = resourceMapper.findByRefAndUri(serverRef, resourceUri).orElse(null);
            if (resource == null) {
                resource = fetchAndStore(serverRef, resourceUri, workspaceId);
            }
            if (resource == null || !Boolean.TRUE.equals(resource.enabled)) {
                return null;
            }
            String name = Utils.truncate("MCP App · " + (localToolName == null || localToolName.isBlank()
                    ? resource.name : localToolName), 120);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("extensionId", extensionId);
            payload.put("serverRef", serverRef);
            payload.put("resourceUri", resourceUri);
            payload.put("toolName", localToolName == null ? "" : localToolName);
            payload.put("toolCallId", toolCallId == null ? "" : toolCallId);
            payload.put("content", content == null ? "" : content);
            payload.put("structuredContent", parseJsonOrNull(structuredContentJson));
            payload.put("isError", false);
            String payloadJson = Utils.stringifyOrFallback(payload, "{}");
            if (payloadJson.length() > MAX_WIDGET_PAYLOAD_CHARS) {
                payload.put("structuredContent", null);
                payload.put("content", Utils.truncate(content == null ? "" : content, MAX_WIDGET_PAYLOAD_CHARS / 2));
                payloadJson = Utils.stringifyOrFallback(payload, "{}");
            }
            return insertWidget(workspaceId, sessionId, runId > 0 ? runId : null, name, resource.html, userId,
                    WidgetApi.KIND_MCP_APP, serverRef, resourceUri, payloadJson);
        } catch (RuntimeException e) {
            log.warn("MCP App 交互产物生成失败（tool={}，uri={}）：{}", localToolName, resourceUri, e.getMessage());
            return null;
        }
    }

    // ---------------------------------------------------------------- 管理端：审查 / 禁用 UI 资源

    @Override
    public PageResult<UiResourceView> listUiResources(PageQuery query) {
        List<UiResourceView> all = resourceMapper.listAll().stream().map(McpAppService::toView).toList();
        return PageResult.slice(all, query == null ? new PageQuery(1, 10) : query);
    }

    @Override
    public UiResourceContent getUiResourceContent(long id) {
        McpUiResourceRow row = resourceMapper.findById(id)
                .orElseThrow(() -> new NotFoundException("MCP UI 资源不存在：" + id));
        return new UiResourceContent(toView(row), row.html == null ? "" : row.html);
    }

    @Override
    public UiResourceView setUiResourceEnabled(long id, boolean enabled, long actorId) {
        McpUiResourceRow row = resourceMapper.findById(id)
                .orElseThrow(() -> new NotFoundException("MCP UI 资源不存在：" + id));
        Map<String, Object> before = snapshot(row);
        resourceMapper.updateEnabled(id, enabled, Instant.now());
        row.enabled = enabled;
        row.updatedAt = Instant.now();
        AuditChanges.record("mcpUiResource", before, snapshot(row));
        return toView(row);
    }

    @Override
    public RefreshResult refreshUiResources(String serverRef, long workspaceId, long actorId) {
        String ref = Utils.requireText(serverRef, "serverRef", MAX_SERVER_REF_CHARS);
        McpGatewayClient client = requireGatewayClient();
        List<McpToolDefinition> tools = client.listTools(ref, workspaceId);
        Set<String> uris = new LinkedHashSet<>();
        for (McpToolDefinition tool : tools) {
            if (tool.uiResourceUri() != null && validResourceUri(tool.uiResourceUri())) {
                uris.add(tool.uiResourceUri());
            }
        }
        int fetched = 0;
        List<String> errors = new ArrayList<>();
        for (String uri : uris) {
            try {
                McpUiResourceRow stored = fetchAndStore(ref, uri, workspaceId);
                if (stored != null) {
                    fetched++;
                }
            } catch (RuntimeException e) {
                errors.add(uri + "：" + Utils.errorMessage(e, 200));
            }
        }
        List<UiResourceView> items = resourceMapper.listByServer(ref).stream().map(McpAppService::toView).toList();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("serverRef", ref);
        after.put("discovered", uris.size());
        after.put("fetched", fetched);
        after.put("errors", errors.size());
        AuditChanges.record("mcpUiResourcesRefresh", null, after);
        return new RefreshResult(ref, uris.size(), fetched, List.copyOf(errors), items);
    }

    // ---------------------------------------------------------------- 工作台 MCP App 桥接

    @Override
    public List<UiToolView> listWidgetTools(long workspaceId, long userId, long widgetId) {
        HtmlWidgetRow widget = requireMcpAppWidget(workspaceId, userId, widgetId, SessionRole.VIEWER);
        Map<String, Object> payload = payloadOf(widget);
        String serverRef = stringValue(payload.get("serverRef"), widget.sourceRef);
        if (serverRef == null || serverRef.isBlank()) {
            throw new IllegalArgumentException("MCP App 缺少 Server 信息");
        }
        List<UiToolView> out = new ArrayList<>();
        for (McpToolDefinition tool : requireGatewayClient().listTools(serverRef, workspaceId)) {
            out.add(new UiToolView(tool.name(), tool.description(), tool.inputSchemaJson(), tool.readOnly(),
                    tool.destructive(), tool.uiResourceUri()));
        }
        return out;
    }

    @Override
    public UiToolCallResult callWidgetTool(long workspaceId, long userId, long widgetId, String toolName,
            String argumentsJson, boolean confirmed) {
        HtmlWidgetRow widget = requireMcpAppWidget(workspaceId, userId, widgetId, SessionRole.PARTICIPANT);
        requireResourceEnabled(widget);
        String name = toolName == null ? "" : toolName.trim();
        if (name.isEmpty() || name.length() > 120 || name.contains("__")) {
            throw new IllegalArgumentException("工具名不合法：" + toolName);
        }
        String args = argumentsJson == null || argumentsJson.isBlank() ? "{}" : argumentsJson.trim();
        if (args.length() > MAX_TOOL_ARGS_CHARS) {
            throw new IllegalArgumentException("工具参数超过 " + MAX_TOOL_ARGS_CHARS + " 字符上限");
        }
        Map<String, Object> payload = payloadOf(widget);
        String extensionId = stringValue(payload.get("extensionId"), null);
        if (extensionId == null || extensionId.isBlank()) {
            throw new IllegalArgumentException("MCP App 缺少插件标识，无法调用工具");
        }
        String fullName = extensionId + "__" + name;
        ToolGateway.UiToolOutcome outcome = toolGateway.invokeUiTool(workspaceId, widget.sessionId, userId,
                new ToolCall("mcp-app-" + UUID.randomUUID(), fullName, args), confirmed);
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("widgetId", widgetId);
        change.put("sessionId", widget.sessionId);
        change.put("tool", fullName);
        if (outcome.confirmationRequired()) {
            change.put("status", "CONFIRMATION_REQUIRED");
            AuditChanges.record("mcpAppToolCall", null, change);
            return new UiToolCallResult("CONFIRMATION_REQUIRED", name, args, "", false, null);
        }
        ToolResult result = outcome.result();
        change.put("status", result.error() ? "ERROR" : "OK");
        AuditChanges.record("mcpAppToolCall", null, change);
        return new UiToolCallResult(result.error() ? "ERROR" : "OK", name, args, result.content(),
                result.error(), null);
    }

    @Override
    public void updateWidgetContext(long workspaceId, long userId, long widgetId, String contentJson,
            String structuredContentJson) {
        HtmlWidgetRow widget = requireMcpAppWidget(workspaceId, userId, widgetId, SessionRole.PARTICIPANT);
        requireResourceEnabled(widget);
        Object content = parseJsonOrNull(contentJson);
        Object structured = parseJsonOrNull(structuredContentJson);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("content", content);
        context.put("structuredContent", structured);
        String json = Utils.stringifyOrFallback(context, "{}");
        if (json.length() > MAX_CONTEXT_CHARS) {
            throw new IllegalArgumentException("界面上下文超过 " + MAX_CONTEXT_CHARS + " 字符上限");
        }
        Instant now = Instant.now();
        McpUiContextRow existing = contextMapper.findByWidgetId(widgetId).orElse(null);
        McpUiContextRow row = new McpUiContextRow();
        row.widgetId = widgetId;
        row.sessionId = widget.sessionId;
        row.workspaceId = workspaceId;
        row.serverRef = widget.sourceRef == null ? "" : widget.sourceRef;
        row.resourceUri = widget.sourceUri == null ? "" : widget.sourceUri;
        row.contextJson = json;
        row.updatedAt = now;
        if (existing == null) {
            row.createdAt = now;
            contextMapper.insert(row);
        } else {
            contextMapper.updateByWidget(row);
        }
        AuditChanges.record("mcpAppContext", null, Map.of("widgetId", widgetId, "size", json.length()));
    }

    // ---------------------------------------------------------------- 内部工具

    private McpUiResourceRow fetchAndStore(String serverRef, String uri, long workspaceId) {
        if (serverRef == null || serverRef.isBlank() || serverRef.length() > MAX_SERVER_REF_CHARS) {
            throw new IllegalArgumentException("serverRef 不合法");
        }
        if (!validResourceUri(uri)) {
            throw new IllegalArgumentException("仅支持 ui:// 交互界面资源：" + uri);
        }
        McpResourceContent content = requireGatewayClient().readResource(serverRef, uri, workspaceId);
        String html = content.text();
        if (html == null || html.isBlank()) {
            throw new IllegalArgumentException("UI 资源内容为空：" + uri);
        }
        if (html.length() > MAX_RESOURCE_CHARS) {
            throw new IllegalArgumentException("UI 资源超过 " + MAX_RESOURCE_CHARS + " 字符上限：" + uri);
        }
        String mime = content.mimeType() == null ? "" : content.mimeType().trim().toLowerCase();
        if (!mime.contains("html")) {
            throw new IllegalArgumentException("UI 资源必须为 HTML（实际 " + mime + "）：" + uri);
        }
        Instant now = Instant.now();
        McpUiResourceRow existing = resourceMapper.findByRefAndUri(serverRef, uri).orElse(null);
        if (existing != null) {
            existing.name = resourceName(uri, existing.name);
            existing.mimeType = Utils.truncate(mime, 120);
            existing.html = html;
            existing.sha256 = Utils.sha256Hex(html);
            existing.sizeBytes = (long) html.length();
            existing.fetchedAt = now;
            existing.updatedAt = now;
            resourceMapper.updateContent(existing);
            return existing;
        }
        McpUiResourceRow row = new McpUiResourceRow();
        row.serverRef = serverRef;
        row.resourceUri = uri;
        row.name = resourceName(uri, null);
        row.mimeType = Utils.truncate(mime, 120);
        row.html = html;
        row.sha256 = Utils.sha256Hex(html);
        row.sizeBytes = (long) html.length();
        row.enabled = true;
        row.fetchedAt = now;
        row.updatedAt = now;
        resourceMapper.insert(row);
        return row;
    }

    private WidgetApi.HtmlWidgetView insertWidget(long workspaceId, long sessionId, Long runId, String name,
            String html, Long userId, String kind, String sourceRef, String sourceUri, String payloadJson) {
        int version = widgetMapper.maxVersion(sessionId, name) + 1;
        Instant now = Instant.now();
        HtmlWidgetRow row = new HtmlWidgetRow();
        row.workspaceId = workspaceId;
        row.sessionId = sessionId;
        row.runId = runId;
        row.name = name;
        row.version = version;
        row.html = html == null ? "" : html;
        row.createdBy = userId;
        row.createdAt = now;
        row.kind = kind;
        row.sourceRef = sourceRef;
        row.sourceUri = sourceUri;
        row.payloadJson = payloadJson;
        widgetMapper.insert(row);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("widgetId", row.id);
        payload.put("name", name);
        payload.put("version", version);
        payload.put("kind", kind);
        if (sourceRef != null) {
            payload.put("sourceRef", sourceRef);
        }
        if (sourceUri != null) {
            payload.put("sourceUri", sourceUri);
        }
        SessionEventRow event = new SessionEventRow();
        event.sessionId = sessionId;
        event.runId = runId;
        event.seq = 0;
        event.type = "HTML_WIDGET";
        event.payloadJson = Utils.stringifyOrFallback(payload, "{}");
        event.createdAt = now;
        sessionEventMapper.insert(event);
        sessionEventHub.publish(sessionId, new SessionEventView(event.id, event.runId, 0, event.type,
                event.payloadJson, event.createdAt));
        return new WidgetApi.HtmlWidgetView(row.id, row.sessionId, row.runId, name, version, now, kind, sourceRef,
                sourceUri);
    }

    private HtmlWidgetRow requireMcpAppWidget(long workspaceId, long userId, long widgetId, SessionRole minRole) {
        HtmlWidgetRow widget = widgetMapper.findById(widgetId)
                .orElseThrow(() -> new NotFoundException("交互产物不存在"));
        if (!WidgetApi.KIND_MCP_APP.equals(widget.kind)) {
            throw new IllegalArgumentException("该交互产物不是 MCP App");
        }
        sessionAccess.require(workspaceId, userId, widget.sessionId, minRole);
        return widget;
    }

    private void requireResourceEnabled(HtmlWidgetRow widget) {
        if (widget.sourceRef == null || widget.sourceUri == null) {
            throw new IllegalArgumentException("MCP App 缺少资源引用");
        }
        McpUiResourceRow resource = resourceMapper.findByRefAndUri(widget.sourceRef, widget.sourceUri)
                .orElseThrow(() -> new NotFoundException("MCP UI 资源不存在"));
        if (!Boolean.TRUE.equals(resource.enabled)) {
            throw new AccessDeniedException("该 MCP App UI 资源已被管理员禁用");
        }
    }

    private McpGatewayClient requireGatewayClient() {
        McpGatewayClient client = gatewayClientProvider.getIfAvailable();
        if (client == null) {
            throw new IllegalStateException("MCP 网关未启用，无法读取 MCP App 资源");
        }
        return client;
    }

    private static boolean validResourceUri(String uri) {
        return uri != null && uri.startsWith(MCP_APP_SCHEME) && uri.length() > MCP_APP_SCHEME.length()
                && uri.length() <= MAX_URI_CHARS && uri.chars().noneMatch(ch -> Character.isWhitespace(ch)
                        || Character.isISOControl(ch));
    }

    private static String resourceName(String uri, String fallback) {
        String name = uri.startsWith(MCP_APP_SCHEME) ? uri.substring(MCP_APP_SCHEME.length()) : uri;
        if (name.isBlank()) {
            name = fallback == null ? uri : fallback;
        }
        return Utils.truncate(name, 200);
    }

    private static Map<String, Object> payloadOf(HtmlWidgetRow widget) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (widget.payloadJson == null || widget.payloadJson.isBlank()) {
            return out;
        }
        try {
            Object parsed = Utils.jsonMapper().readValue(widget.payloadJson, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    out.put(String.valueOf(entry.getKey()), entry.getValue());
                }
            }
        } catch (RuntimeException ignored) {
            // 损坏的 payload 按空对象处理
        }
        return out;
    }

    private static String stringValue(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private static Object parseJsonOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return Utils.jsonMapper().readValue(json, Object.class);
        } catch (RuntimeException e) {
            return json;
        }
    }

    private static UiResourceView toView(McpUiResourceRow row) {
        return new UiResourceView(row.id, row.serverRef, row.resourceUri, row.name, row.mimeType,
                row.sizeBytes == null ? 0 : row.sizeBytes, row.sha256, Boolean.TRUE.equals(row.enabled),
                row.fetchedAt, row.updatedAt);
    }

    private static Map<String, Object> snapshot(McpUiResourceRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("serverRef", row.serverRef);
        out.put("resourceUri", row.resourceUri);
        out.put("enabled", Boolean.TRUE.equals(row.enabled));
        out.put("sha256", row.sha256);
        return out;
    }
}
