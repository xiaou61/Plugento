package io.github.xiaou61.plugento.intent;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.tool.ModuleToolProvider;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 内联澄清内置只读工具 ask_user_question（ADR-0044 v2-A）：
 * 仅 features.intent=true 且 intent.clarify=true 时对 NATIVE Run 可见/可调用；只读免确认、无副作用、不写审计；
 * 同一 Run 只允许成功调用一次（单实例内存有界集合，与 SessionEventHub 同一前提：一个 Run 在单实例执行）。
 */
@Component
public class AskUserQuestionToolProvider implements ModuleToolProvider {

    public static final String EXTENSION_ID = "intent";
    public static final String TOOL_ASK_USER_QUESTION = "ask_user_question";

    private static final int SCHEMA_MAX_QUESTIONS = 3;
    private static final int MAX_QUESTION_CHARS = 300;
    private static final int MAX_HEADER_CHARS = 12;
    private static final int MIN_OPTIONS = 2;
    private static final int MAX_OPTIONS = 4;
    private static final int MAX_TRACKED_RUNS = 512;

    private static final ToolDescriptor DESCRIPTOR = new ToolDescriptor(
            TOOL_ASK_USER_QUESTION,
            "当请求存在会影响结果或工具参数、且无法从上下文或工具查证的歧义时，向用户提出 1-3 个澄清问题"
                    + "（可给 2-4 个选项或省略为自由文本）；每轮最多调用一次，调用后请结束本轮等待用户回答，不要继续调用其他工具。",
            """
                    {"type":"object","properties":{"questions":{"type":"array","minItems":1,"maxItems":3,"items":{"type":"object","properties":{"header":{"type":"string"},"question":{"type":"string"},"options":{"type":"array","minItems":2,"maxItems":4,"items":{"type":"object","properties":{"label":{"type":"string"},"description":{"type":"string"}},"required":["label"]}},"multiSelect":{"type":"boolean"}},"required":["question"]}}},"required":["questions"]}
                    """.trim(),
            true, false, EXTENSION_ID, List.of("澄清提问", "向用户提问"));

    private final PlatformSettingsApi settingsApi;
    /** runId → 已提问标记；LRU 有界（最多 MAX_TRACKED_RUNS 个 Run），避免长进程内存无限增长。 */
    private final Map<String, Boolean> askedRuns = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > MAX_TRACKED_RUNS;
                }
            });

    public AskUserQuestionToolProvider(PlatformSettingsApi settingsApi) {
        this.settingsApi = settingsApi;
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
        return settingsApi.isFeatureEnabled(workspaceId, EXTENSION_ID)
                && settingsApi.getBoolean(workspaceId, "intent.clarify");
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
            return new ToolResult(context.toolCallId(), "意图与澄清未开启", true, List.of());
        }
        if (!TOOL_ASK_USER_QUESTION.equals(toolName)) {
            return new ToolResult(context.toolCallId(), "未知工具：" + toolName, true, List.of());
        }
        String runKey = String.valueOf(context.runId());
        if (alreadyAsked(runKey)) {
            return duplicateResult(context);
        }
        int maxQuestions = clampQuestions(settingsApi.getInt(context.workspaceId(), "intent.maxClarifyQuestions"));
        try {
            validate(parseArgs(argumentsJson), maxQuestions);
        } catch (IllegalArgumentException e) {
            return new ToolResult(context.toolCallId(), e.getMessage(), true, List.of());
        }
        if (!claimAsk(runKey)) {
            return duplicateResult(context);
        }
        return new ToolResult(context.toolCallId(), "问题已呈现给用户，请结束本轮等待回答，不要继续调用工具。",
                false, List.of());
    }

    private void validate(JsonNode args, int maxQuestions) {
        JsonNode questions = args.get("questions");
        if (questions == null || !questions.isArray() || questions.isEmpty()) {
            throw new IllegalArgumentException("questions 不能为空");
        }
        if (questions.size() > maxQuestions) {
            throw new IllegalArgumentException("questions 最多 " + maxQuestions + " 条");
        }
        int index = 0;
        for (JsonNode item : questions) {
            index++;
            String prefix = "第 " + index + " 个问题";
            if (item == null || !item.isObject()) {
                throw new IllegalArgumentException(prefix + "格式不正确");
            }
            String question = requiredText(item, "question");
            if (question.isEmpty()) {
                throw new IllegalArgumentException(prefix + "的 question 不能为空");
            }
            if (question.length() > MAX_QUESTION_CHARS) {
                throw new IllegalArgumentException(prefix + "的 question 过长（最多 " + MAX_QUESTION_CHARS + " 字）");
            }
            String header = optionalText(item, "header", prefix + "的 header");
            if (header.length() > MAX_HEADER_CHARS) {
                throw new IllegalArgumentException(prefix + "的 header 过长（最多 " + MAX_HEADER_CHARS + " 字）");
            }
            JsonNode options = item.get("options");
            if (options != null && !options.isNull()) {
                validateOptions(options, prefix);
            }
        }
    }

    private static void validateOptions(JsonNode options, String prefix) {
        if (!options.isArray() || options.size() < MIN_OPTIONS || options.size() > MAX_OPTIONS) {
            throw new IllegalArgumentException(prefix + "的 options 需为 " + MIN_OPTIONS + "-" + MAX_OPTIONS + " 项");
        }
        for (JsonNode option : options) {
            if (option == null || !option.isObject()) {
                throw new IllegalArgumentException(prefix + "的 options 项格式不正确");
            }
            if (requiredText(option, "label").isEmpty()) {
                throw new IllegalArgumentException(prefix + "的 options 项 label 不能为空");
            }
            optionalText(option, "description", prefix + "的 options.description");
        }
    }

    private static String requiredText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return "";
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException(field + " 必须为字符串");
        }
        return value.asText("").trim();
    }

    private static String optionalText(JsonNode node, String field, String label) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return "";
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException(label + " 必须为字符串");
        }
        return value.asText("").trim();
    }

    private static int clampQuestions(int configured) {
        return Math.max(1, Math.min(SCHEMA_MAX_QUESTIONS, configured));
    }

    private boolean alreadyAsked(String runKey) {
        synchronized (askedRuns) {
            return askedRuns.containsKey(runKey);
        }
    }

    private boolean claimAsk(String runKey) {
        synchronized (askedRuns) {
            if (askedRuns.containsKey(runKey)) {
                return false;
            }
            askedRuns.put(runKey, Boolean.TRUE);
            return true;
        }
    }

    private static ToolResult duplicateResult(ToolInvocationContext context) {
        return new ToolResult(context.toolCallId(), "本轮已经向用户提过问题，请结束本轮等待回答", true, List.of());
    }

    private static JsonNode parseArgs(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return Utils.jsonMapper().createObjectNode();
        }
        try {
            JsonNode node = Utils.jsonMapper().readTree(argumentsJson);
            return node == null || !node.isObject() ? Utils.jsonMapper().createObjectNode() : node;
        } catch (Exception e) {
            throw new IllegalArgumentException("工具参数不是合法 JSON");
        }
    }
}
