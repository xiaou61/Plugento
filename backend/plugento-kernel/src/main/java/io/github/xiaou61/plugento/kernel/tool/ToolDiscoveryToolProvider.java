package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.Texts;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.tool.ModuleToolProvider;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.application.AgentProfileService;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 渐进披露内置发现工具（ADR-0035，仅 tools.progressive 开启时可用）：
 * tool_search（关键词/命名空间检索）与 tool_describe（按全名展开完整描述）。
 * 只在当前 Agent 已授权（pluginKeys）且工作区已启用的工具集内查找；不执行任何业务操作。
 */
@Component
public class ToolDiscoveryToolProvider implements ModuleToolProvider {

    public static final String EXTENSION_ID = "builtin-tools";
    public static final String TOOL_SEARCH = "tool_search";
    public static final String TOOL_DESCRIBE = "tool_describe";
    /** 保留的发现工具名：插件/其它模块不能占用（ToolRegistry 解析与列表时内核发现工具优先）。 */
    public static final Set<String> RESERVED_NAMES = Set.of(TOOL_SEARCH, TOOL_DESCRIBE);

    private static final int DEFAULT_LIMIT = 8;
    private static final int MAX_LIMIT = 20;
    private static final int MAX_DESCRIBE = 10;
    private static final int NAMESPACE_DESC_CHARS = 80;

    private static final ToolDescriptor SEARCH_DESCRIPTOR = new ToolDescriptor(
            TOOL_SEARCH,
            "在当前 Agent 已授权的工具中按关键词（短名/全名/描述子串，大小写不敏感）检索工具，返回完整工具描述并在后续步骤可直接调用；"
                    + "传 namespace 且 query 为空时列出该命名空间下的工具索引。尽量一次 describe 多个候选工具，减少往返。",
            """
                    {"type":"object","properties":{"query":{"type":"string","description":"关键词（工具短名/全名/描述子串）"},"namespace":{"type":"string","description":"命名空间（可选，如插件或模块 id）"},"limit":{"type":"integer","minimum":1,"maximum":20,"description":"最多返回数量，默认 8"}}}
                    """.trim(),
            true, false, EXTENSION_ID);

    private static final ToolDescriptor DESCRIBE_DESCRIPTOR = new ToolDescriptor(
            TOOL_DESCRIBE,
            "按工具全名返回完整工具描述（单次最多 10 个），返回后可在后续步骤直接调用；未找到或未授权统一返回错误。"
                    + "尽量一次 describe 多个候选工具，减少往返。",
            """
                    {"type":"object","properties":{"names":{"type":"array","items":{"type":"string"},"description":"工具全名列表（最多 10 个）"}},"required":["names"]}
                    """.trim(),
            true, false, EXTENSION_ID);

    private final PlatformSettingsApi settingsApi;
    private final ToolRegistry toolRegistry;
    private final AgentProfileMapper agentProfileMapper;

    public ToolDiscoveryToolProvider(PlatformSettingsApi settingsApi, ToolRegistry toolRegistry,
            AgentProfileMapper agentProfileMapper) {
        this.settingsApi = settingsApi;
        this.toolRegistry = toolRegistry;
        this.agentProfileMapper = agentProfileMapper;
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
    public boolean available(long workspaceId) {
        return settingsApi.getBoolean(workspaceId, "tools.progressive");
    }

    @Override
    public boolean requiresPluginGrant() {
        return false;
    }

    @Override
    public List<ToolDescriptor> listTools() {
        return List.of(SEARCH_DESCRIPTOR, DESCRIBE_DESCRIPTOR);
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
        if (!available(context.workspaceId())) {
            return new ToolResult(context.toolCallId(), "工具不可用（渐进披露未开启）", true, List.of());
        }
        try {
            List<ToolDescriptor> candidates = candidates(context);
            if (TOOL_SEARCH.equals(toolName)) {
                return search(argumentsJson, context, candidates);
            }
            if (TOOL_DESCRIBE.equals(toolName)) {
                return describe(argumentsJson, context, candidates);
            }
            return jsonError(context, "未知工具：" + toolName);
        } catch (IllegalArgumentException e) {
            return jsonError(context, e.getMessage());
        } catch (RuntimeException e) {
            return new ToolResult(context.toolCallId(),
                    "工具执行失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()),
                    true, List.of());
        }
    }

    /** 当前 Agent 已授权且工作区已启用的工具（与 ToolGatewayImpl 的 pluginKeys 校验口径一致）。 */
    private List<ToolDescriptor> candidates(ToolInvocationContext context) {
        List<String> allowedPlugins = null;
        if (context.agentProfileId() != null) {
            AgentProfileRow agent = agentProfileMapper
                    .findById(context.agentProfileId(), context.workspaceId()).orElse(null);
            allowedPlugins = agent == null ? null : AgentProfileService.parsePluginKeys(agent.pluginKeysJson);
        }
        return toolRegistry.listDescriptors(context.workspaceId(), allowedPlugins);
    }

    private ToolResult search(String argumentsJson, ToolInvocationContext context,
            List<ToolDescriptor> candidates) {
        JsonNode args = parseArgs(argumentsJson);
        String query = args.path("query").asText("").trim();
        String namespace = args.path("namespace").asText("").trim();
        int limit = args.has("limit") && args.path("limit").isNumber() ? args.path("limit").asInt() : DEFAULT_LIMIT;
        limit = Math.max(1, Math.min(MAX_LIMIT, limit));
        String nsFilter = namespace.isEmpty() ? null : namespace;
        if (query.isEmpty()) {
            if (nsFilter == null) {
                return jsonError(context, "tool_search 需要 query 或 namespace");
            }
            List<ToolDescriptor> inNamespace = candidates.stream()
                    .filter(tool -> nsFilter.equals(tool.origin()))
                    .toList();
            List<Map<String, Object>> index = new ArrayList<>();
            for (ToolDescriptor tool : inNamespace) {
                if (index.size() >= limit) {
                    break;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", tool.name());
                item.put("description", Texts.truncate(tool.description() == null ? "" : tool.description(),
                        NAMESPACE_DESC_CHARS));
                index.add(item);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("namespace", nsFilter);
            out.put("total", inNamespace.size());
            out.put("tools", index);
            return new ToolResult(context.toolCallId(), Json.stringifyOrFallback(out, "{}"), false, List.of());
        }
        String needle = query.toLowerCase(Locale.ROOT);
        List<ToolDescriptor> matched = new ArrayList<>();
        for (ToolDescriptor tool : candidates) {
            if (nsFilter != null && !nsFilter.equals(tool.origin())) {
                continue;
            }
            String name = tool.name() == null ? "" : tool.name();
            String shortName = shortName(name);
            String description = tool.description() == null ? "" : tool.description();
            if (name.toLowerCase(Locale.ROOT).contains(needle)
                    || shortName.toLowerCase(Locale.ROOT).contains(needle)
                    || description.toLowerCase(Locale.ROOT).contains(needle)) {
                matched.add(tool);
            }
        }
        matched.sort(Comparator.comparingInt(tool -> matchRank(tool, needle)));
        List<ToolDescriptor> limited = new ArrayList<>();
        for (ToolDescriptor tool : matched) {
            if (limited.size() >= limit) {
                break;
            }
            limited.add(tool);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", matched.size());
        out.put("tools", limited);
        return new ToolResult(context.toolCallId(), Json.stringifyOrFallback(out, "{}"), false, List.of());
    }

    private ToolResult describe(String argumentsJson, ToolInvocationContext context,
            List<ToolDescriptor> candidates) {
        JsonNode args = parseArgs(argumentsJson);
        JsonNode namesNode = args.path("names");
        if (!namesNode.isArray() || namesNode.isEmpty()) {
            return jsonError(context, "names 需为非空字符串数组");
        }
        List<String> names = new ArrayList<>();
        for (JsonNode node : namesNode) {
            String value = node.asText("").trim();
            if (!value.isEmpty()) {
                names.add(value);
            }
        }
        if (names.isEmpty()) {
            return jsonError(context, "names 需为非空字符串数组");
        }
        if (names.size() > MAX_DESCRIBE) {
            return jsonError(context, "tool_describe 单次最多 " + MAX_DESCRIBE + " 个工具");
        }
        Map<String, ToolDescriptor> byName = new LinkedHashMap<>();
        for (ToolDescriptor tool : candidates) {
            byName.put(tool.name(), tool);
        }
        List<ToolDescriptor> found = new ArrayList<>();
        for (String name : names) {
            ToolDescriptor descriptor = byName.get(name);
            if (descriptor == null) {
                // 不区分「不存在」与「未授权」，避免泄露当前 Agent 工具范围
                return jsonError(context, "工具不存在或未授权");
            }
            found.add(descriptor);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tools", found);
        return new ToolResult(context.toolCallId(), Json.stringifyOrFallback(out, "{}"), false, List.of());
    }

    private static int matchRank(ToolDescriptor tool, String needle) {
        String name = tool.name() == null ? "" : tool.name().toLowerCase(Locale.ROOT);
        String shortName = shortName(name);
        if (name.equals(needle) || shortName.equals(needle)) {
            return 0;
        }
        if (name.contains(needle) || shortName.contains(needle)) {
            return 1;
        }
        return 2;
    }

    private static String shortName(String name) {
        int index = name == null ? -1 : name.lastIndexOf("__");
        return index >= 0 ? name.substring(index + 2) : name;
    }

    private static ToolResult jsonError(ToolInvocationContext context, String message) {
        return new ToolResult(context.toolCallId(),
                Json.stringifyOrFallback(Map.of("error", message == null ? "工具调用失败" : message), "{}"),
                false, List.of());
    }

    private static JsonNode parseArgs(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return Json.mapper().createObjectNode();
        }
        try {
            JsonNode node = Json.mapper().readTree(argumentsJson);
            return node == null || !node.isObject() ? Json.mapper().createObjectNode() : node;
        } catch (Exception e) {
            throw new IllegalArgumentException("工具参数不是合法 JSON");
        }
    }
}
