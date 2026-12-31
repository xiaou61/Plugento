package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.SessionEventView;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.tool.ModuleToolProvider;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.event.SessionEventHub;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetMapper;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventRow;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 交互式 HTML 产物内置工具（rc.3）：html_widget{name?, html} 把一段自包含 HTML 生成版本化小组件
 * （同名版本号递增、每版保留），写入 html_widgets 并广播 HTML_WIDGET 会话事件；
 * 渲染时由工作台放入 sandbox iframe（无同源权限），只读不执行业务写操作。
 */
@Component
public class HtmlWidgetToolProvider implements ModuleToolProvider {

    public static final String EXTENSION_ID = "builtin-html-widget";
    public static final String TOOL_HTML_WIDGET = "html_widget";
    private static final int MAX_HTML_CHARS = 200_000;

    private static final ToolDescriptor DESCRIPTOR = new ToolDescriptor(
            TOOL_HTML_WIDGET,
            "生成或更新一个交互式 HTML 小组件（如对账看板、报表、审批表单），按名称自动递增版本并保留每一版；"
                    + "HTML 在沙箱 iframe 中运行，可用 window.parent.postMessage({type:'widget:message', text:'...'}, '*') 回传消息，不能访问登录态或外网。",
            """
                    {"type":"object","properties":{"name":{"type":"string","description":"产物名称（同名则版本递增，默认「交互产物」）"},"html":{"type":"string","description":"自包含的 HTML 文档片段（≤200000 字符）"}},"required":["html"]}
                    """.trim(),
            true, false, EXTENSION_ID, List.of("交互组件", "生成组件"));

    private final HtmlWidgetMapper widgetMapper;
    private final SessionEventMapper sessionEventMapper;
    private final SessionEventHub sessionEventHub;

    public HtmlWidgetToolProvider(HtmlWidgetMapper widgetMapper, SessionEventMapper sessionEventMapper,
            SessionEventHub sessionEventHub) {
        this.widgetMapper = widgetMapper;
        this.sessionEventMapper = sessionEventMapper;
        this.sessionEventHub = sessionEventHub;
    }

    @Override
    public String extensionId() {
        return EXTENSION_ID;
    }

    @Override
    public TrustLevel trustLevel() {
        return TrustLevel.BUILTIN;
    }

    @Override
    public boolean requiresPluginGrant() {
        return false;
    }

    @Override
    public List<ToolDescriptor> listTools() {
        return List.of(DESCRIPTOR);
    }

    @Override
    public ToolResult invoke(String toolName, String argumentsJson) {
        return invoke(toolName, argumentsJson, null);
    }

    @Override
    public ToolResult invoke(String toolName, String argumentsJson, ToolInvocationContext context) {
        if (context == null) {
            return new ToolResult(null, "该工具需要 Run 上下文", true, List.of());
        }
        if (!TOOL_HTML_WIDGET.equals(toolName)) {
            return new ToolResult(context.toolCallId(), "未知工具：" + toolName, true, List.of());
        }
        if (context.sessionId() == null) {
            return new ToolResult(context.toolCallId(), "缺少会话上下文，无法生成 HTML 产物", true, List.of());
        }
        try {
            JsonNode args = Utils.jsonMapper().readTree(argumentsJson == null || argumentsJson.isBlank()
                    ? "{}" : argumentsJson);
            String html = args.path("html").asText("").trim();
            if (html.isEmpty()) {
                throw new IllegalArgumentException("html 不能为空");
            }
            if (html.length() > MAX_HTML_CHARS) {
                throw new IllegalArgumentException("html 超过 " + MAX_HTML_CHARS + " 字符上限");
            }
            String name = args.path("name").asText("").trim();
            if (name.isEmpty()) {
                name = "交互产物";
            }
            name = Utils.truncate(name, 120);
            long sessionId = context.sessionId();
            int version = widgetMapper.maxVersion(sessionId, name) + 1;
            Instant now = Instant.now();
            HtmlWidgetRow row = new HtmlWidgetRow();
            row.workspaceId = context.workspaceId();
            row.sessionId = sessionId;
            row.runId = context.runId() > 0 ? context.runId() : null;
            row.name = name;
            row.version = version;
            row.html = html;
            row.createdBy = context.userId();
            row.createdAt = now;
            row.kind = "HTML";
            widgetMapper.insert(row);
            // 时间线事件 + 实时广播（前端据此刷新 HTML 产物列表）
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("widgetId", row.id);
            payload.put("name", name);
            payload.put("version", version);
            payload.put("kind", "HTML");
            SessionEventRow event = new SessionEventRow();
            event.sessionId = sessionId;
            event.runId = row.runId;
            event.seq = 0;
            event.type = "HTML_WIDGET";
            event.payloadJson = Utils.stringifyOrFallback(payload, "{}");
            event.createdAt = now;
            sessionEventMapper.insert(event);
            sessionEventHub.publish(sessionId, new SessionEventView(event.id, event.runId, 0, event.type,
                    event.payloadJson, event.createdAt));
            return new ToolResult(context.toolCallId(),
                    "已生成 HTML 产物「" + name + "」v" + version + "（widgetId=" + row.id + "）", false, List.of());
        } catch (IllegalArgumentException e) {
            return new ToolResult(context.toolCallId(), e.getMessage(), true, List.of());
        } catch (RuntimeException e) {
            return new ToolResult(context.toolCallId(),
                    "生成 HTML 产物失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()),
                    true, List.of());
        }
    }
}
