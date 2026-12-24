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
import io.github.xiaou61.plugento.kernel.extension.ExtensionManager;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunRow;
import io.github.xiaou61.plugento.kernel.persistence.SkillMapper;
import io.github.xiaou61.plugento.kernel.persistence.SkillRow;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 技能渐进披露的只读读取工具（ADR-0035，仅 skills.progressive 开启时可用）：
 * 只能读取当前 Agent 绑定（skillKeys）∪ 本 Run 指定（runs.skill_key）的插件技能或自定义技能；
 * 支持按 Markdown 二级标题（## xxx）读取单个章节；不提供任意路径读取。
 */
@Component
public class SkillReadToolProvider implements ModuleToolProvider {

    public static final String EXTENSION_ID = "builtin-skills";
    public static final String TOOL_SKILL_READ = "skill_read";
    private static final int MAX_CHARS = 12000;
    private static final Pattern H2 = Pattern.compile("^##\\s+(.+?)\\s*$");

    private static final ToolDescriptor DESCRIPTOR = new ToolDescriptor(
            TOOL_SKILL_READ,
            "读取当前 Agent 已绑定的技能（或本次对话点名的技能）：section 为空返回大纲与正文，传入二级标题"
                    + "（Markdown `## 标题`）时只返回该章节（含子级小节）；技能不在允许范围内统一返回错误。",
            """
                    {"type":"object","properties":{"skillKey":{"type":"string","description":"技能 key"},"section":{"type":"string","description":"Markdown 二级标题（## 标题），留空返回大纲与正文"}},"required":["skillKey"]}
                    """.trim(),
            true, false, EXTENSION_ID);

    private final PlatformSettingsApi settingsApi;
    private final ExtensionManager extensionManager;
    private final SkillMapper skillMapper;
    private final RunMapper runMapper;
    private final AgentProfileMapper agentProfileMapper;

    public SkillReadToolProvider(PlatformSettingsApi settingsApi, ExtensionManager extensionManager,
            SkillMapper skillMapper, RunMapper runMapper, AgentProfileMapper agentProfileMapper) {
        this.settingsApi = settingsApi;
        this.extensionManager = extensionManager;
        this.skillMapper = skillMapper;
        this.runMapper = runMapper;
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
        return settingsApi.getBoolean(workspaceId, "skills.progressive");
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
        if (!available(context.workspaceId())) {
            return new ToolResult(context.toolCallId(), "工具不可用（渐进披露未开启）", true, List.of());
        }
        if (!TOOL_SKILL_READ.equals(toolName)) {
            return jsonError(context, "未知工具：" + toolName);
        }
        try {
            JsonNode args = parseArgs(argumentsJson);
            String skillKey = args.path("skillKey").asText("").trim();
            String section = args.path("section").asText("").trim();
            if (skillKey.isEmpty()) {
                return jsonError(context, "skillKey 不能为空");
            }
            if (!isAllowed(context, skillKey)) {
                return jsonError(context, "技能不存在或未绑定");
            }
            SkillText skill = resolveSkill(context.workspaceId(), skillKey);
            if (skill == null) {
                return jsonError(context, "技能不存在或未绑定");
            }
            String prompt = skill.prompt() == null ? "" : skill.prompt().strip();
            if (section.isEmpty()) {
                List<String> headings = headings(prompt);
                StringBuilder out = new StringBuilder("技能：").append(skill.name()).append("\n大纲：\n");
                if (headings.isEmpty()) {
                    out.append("- 全文\n");
                } else {
                    for (String heading : headings) {
                        out.append("- ").append(heading).append('\n');
                    }
                }
                out.append('\n');
                if (prompt.length() > MAX_CHARS) {
                    out.append(Texts.truncate(prompt, MAX_CHARS))
                            .append("\n\n（正文超过 ").append(MAX_CHARS).append(" 字符已截断，请用 section 参数按二级标题读取指定章节）");
                } else {
                    out.append(prompt);
                }
                return new ToolResult(context.toolCallId(), out.toString(), false, List.of());
            }
            String target = normalizeSection(section);
            List<String> lines = prompt.lines().toList();
            int start = -1;
            int end = lines.size();
            for (int i = 0; i < lines.size(); i++) {
                String heading = headingOf(lines.get(i));
                if (heading == null) {
                    continue;
                }
                if (start >= 0) {
                    end = i;
                    break;
                }
                if (normalizeSection(heading).equals(target)) {
                    start = i;
                }
            }
            if (start < 0) {
                return jsonError(context, "未找到章节：" + section);
            }
            String content = String.join("\n", lines.subList(start, end)).strip();
            return new ToolResult(context.toolCallId(), Texts.truncate(content, MAX_CHARS), false, List.of());
        } catch (IllegalArgumentException e) {
            return jsonError(context, e.getMessage());
        } catch (RuntimeException e) {
            return new ToolResult(context.toolCallId(),
                    "工具执行失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()),
                    true, List.of());
        }
    }

    /** 允许读取的技能 = 当前 Agent skillKeys ∪ 本 Run 的 runs.skill_key。 */
    private boolean isAllowed(ToolInvocationContext context, String skillKey) {
        RunRow run = runMapper.findById(context.runId()).orElse(null);
        if (run == null) {
            return false;
        }
        Set<String> allowed = new LinkedHashSet<>();
        if (run.agentProfileId != null) {
            agentProfileMapper.findById(run.agentProfileId, context.workspaceId())
                    .ifPresent(profile -> allowed.addAll(AgentProfileService.parseSkillKeys(profile.skillKeysJson)));
        }
        if (run.skillKey != null && !run.skillKey.isBlank()) {
            allowed.add(run.skillKey.trim());
        }
        return allowed.contains(skillKey);
    }

    private record SkillText(String name, String prompt) {}

    private SkillText resolveSkill(long workspaceId, String skillKey) {
        ExtensionManager.PluginSkill pluginSkill = extensionManager.findSkill(skillKey).orElse(null);
        if (pluginSkill != null) {
            return new SkillText(pluginSkill.name(), pluginSkill.prompt());
        }
        SkillRow row = skillMapper.findByKey(workspaceId, skillKey)
                .filter(item -> item.enabled == null || item.enabled)
                .orElse(null);
        return row == null ? null : new SkillText(row.name, row.promptMd);
    }

    private static List<String> headings(String prompt) {
        List<String> out = new ArrayList<>();
        for (String line : prompt.lines().toList()) {
            String heading = headingOf(line);
            if (heading != null) {
                out.add(heading);
            }
        }
        return out;
    }

    private static String headingOf(String line) {
        if (line == null) {
            return null;
        }
        Matcher matcher = H2.matcher(line.strip());
        return matcher.matches() ? matcher.group(1).strip() : null;
    }

    private static String normalizeSection(String section) {
        String value = section == null ? "" : section.strip();
        while (value.startsWith("#")) {
            value = value.substring(1).strip();
        }
        return value;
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
