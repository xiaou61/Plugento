package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.SessionEventView;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.tool.ModuleToolProvider;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.api.widget.WidgetApi;
import io.github.xiaou61.plugento.kernel.event.SessionEventHub;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetMapper;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventRow;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * A2UI 声明式交互界面内置工具（ADR-0101）：a2ui_widget{name?, spec} 把结构化 UI 描述（组件白名单、
 * 纯数据无 HTML/脚本）保存为 kind=A2UI 的版本化交互产物，由工作台 @plugento/ui 的 A2uiRenderer 声明式渲染；
 * 用户操作经同一回传通道追加到输入框（不自动发送）。
 */
@Component
public class A2uiWidgetToolProvider implements ModuleToolProvider {

    public static final String EXTENSION_ID = "builtin-a2ui-widget";
    public static final String TOOL_A2UI_WIDGET = "a2ui_widget";
    public static final String SPEC_VERSION = "a2ui/v1";
    public static final Set<String> ALLOWED_TYPES = Set.of(
            "Card", "Stack", "Text", "Table", "Form", "Input", "Select", "Button", "Badge", "Alert", "Divider", "List");
    private static final int MAX_SPEC_CHARS = 100_000;
    private static final int MAX_COMPONENTS = 200;

    private static final ToolDescriptor DESCRIPTOR = new ToolDescriptor(
            TOOL_A2UI_WIDGET,
            "生成或更新一个 A2UI 声明式交互界面（结构化 JSON，由前端白名单组件渲染，不写 HTML/脚本）；"
                    + "spec 形如 {version:'a2ui/v1', title, data:{...}, components:[{id:'root', type:'Card', "
                    + "props:{title:'...'}, children:['t1','btn']}]}，可用组件：" + String.join("/", ALLOWED_TYPES.stream().sorted().toList()),
            """
                    {"type":"object","properties":{
                      "name":{"type":"string","description":"产物名称（同名则版本递增，默认「声明式界面」）"},
                      "spec":{"type":"object","description":"A2UI 声明式 UI 描述（components 组件数组 + 可选 data 数据）"}
                    },"required":["spec"]}
                    """.trim(),
            true, false, EXTENSION_ID, List.of("声明式界面", "A2UI"));

    private final HtmlWidgetMapper widgetMapper;
    private final SessionEventMapper sessionEventMapper;
    private final SessionEventHub sessionEventHub;

    public A2uiWidgetToolProvider(HtmlWidgetMapper widgetMapper, SessionEventMapper sessionEventMapper,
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
        if (!TOOL_A2UI_WIDGET.equals(toolName)) {
            return new ToolResult(context.toolCallId(), "未知工具：" + toolName, true, List.of());
        }
        if (context.sessionId() == null) {
            return new ToolResult(context.toolCallId(), "缺少会话上下文，无法生成声明式界面", true, List.of());
        }
        try {
            JsonNode args = Utils.jsonMapper().readTree(argumentsJson == null || argumentsJson.isBlank()
                    ? "{}" : argumentsJson);
            JsonNode spec = args.path("spec");
            validateSpec(spec);
            String specJson = Utils.stringify(spec);
            if (specJson.length() > MAX_SPEC_CHARS) {
                throw new IllegalArgumentException("spec 超过 " + MAX_SPEC_CHARS + " 字符上限");
            }
            String name = args.path("name").asText("").trim();
            if (name.isEmpty()) {
                name = "声明式界面";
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
            row.html = "";
            row.createdBy = context.userId();
            row.createdAt = now;
            row.kind = WidgetApi.KIND_A2UI;
            row.payloadJson = specJson;
            widgetMapper.insert(row);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("widgetId", row.id);
            payload.put("name", name);
            payload.put("version", version);
            payload.put("kind", WidgetApi.KIND_A2UI);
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
                    "已生成声明式界面「" + name + "」v" + version + "（widgetId=" + row.id + "）", false, List.of());
        } catch (IllegalArgumentException e) {
            return new ToolResult(context.toolCallId(), e.getMessage(), true, List.of());
        } catch (RuntimeException e) {
            return new ToolResult(context.toolCallId(),
                    "生成声明式界面失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()),
                    true, List.of());
        }
    }

    /** 校验 A2UI 描述结构：组件白名单、id 唯一、children 为字符串数组（前端渲染器还会再次校验/降级）。 */
    static void validateSpec(JsonNode spec) {
        if (spec == null || !spec.isObject()) {
            throw new IllegalArgumentException("spec 必须是 JSON 对象");
        }
        String version = spec.path("version").asText("");
        if (!version.isBlank() && !SPEC_VERSION.equals(version)) {
            throw new IllegalArgumentException("不支持的 A2UI 版本：" + version + "（仅支持 " + SPEC_VERSION + "）");
        }
        JsonNode components = spec.get("components");
        if (components == null || !components.isArray() || components.isEmpty()) {
            throw new IllegalArgumentException("spec.components 必须是非空数组");
        }
        if (components.size() > MAX_COMPONENTS) {
            throw new IllegalArgumentException("组件数量超过 " + MAX_COMPONENTS + " 上限");
        }
        Set<String> ids = new HashSet<>();
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                throw new IllegalArgumentException("组件必须是对象");
            }
            String id = component.path("id").asText("").trim();
            if (id.isEmpty() || id.length() > 64) {
                throw new IllegalArgumentException("组件缺少合法 id");
            }
            if (!ids.add(id)) {
                throw new IllegalArgumentException("组件 id 重复：" + id);
            }
            String type = component.path("type").asText("").trim();
            if (!ALLOWED_TYPES.contains(type)) {
                throw new IllegalArgumentException("不支持的组件类型：" + type + "（允许：" + ALLOWED_TYPES + "）");
            }
            JsonNode children = component.get("children");
            if (children != null && !children.isNull()) {
                if (!children.isArray()) {
                    throw new IllegalArgumentException("组件 children 必须是字符串数组：" + id);
                }
                for (JsonNode child : children) {
                    if (child == null || !child.isString()) {
                        throw new IllegalArgumentException("组件 children 必须是字符串数组：" + id);
                    }
                }
            }
        }
    }
}
