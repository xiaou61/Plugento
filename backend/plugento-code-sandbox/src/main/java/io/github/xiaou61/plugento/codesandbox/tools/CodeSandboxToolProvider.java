package io.github.xiaou61.plugento.codesandbox.tools;

import io.github.xiaou61.plugento.codesandbox.config.CodeSandboxProperties;
import io.github.xiaou61.plugento.codesandbox.runtime.CodeSandboxRuntime;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.Texts;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.tool.ModuleToolProvider;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 代码执行模块内置工具：python_run（隔离容器执行 Python，非只读，默认走确认卡）。 */
@Component
public class CodeSandboxToolProvider implements ModuleToolProvider {

    private static final Logger log = LoggerFactory.getLogger(CodeSandboxToolProvider.class);
    private static final String EXTENSION_ID = "code-sandbox";
    private static final String TOOL_PYTHON_RUN = "python_run";
    private static final int MAX_CODE_CHARS = 20000;

    private final PlatformSettingsApi settingsApi;
    private final CodeSandboxRuntime runtime;
    private final CodeSandboxProperties properties;

    public CodeSandboxToolProvider(PlatformSettingsApi settingsApi, CodeSandboxRuntime runtime,
            CodeSandboxProperties properties) {
        this.settingsApi = settingsApi;
        this.runtime = runtime;
        this.properties = properties;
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
        return settingsApi.isFeatureEnabled(workspaceId, "code-sandbox");
    }

    @Override
    public boolean requiresPluginGrant() {
        return false;
    }

    @Override
    public List<ToolDescriptor> listTools() {
        String schema = """
                {"type":"object","properties":{"code":{"type":"string","description":"要执行的 Python 代码（同一次 Run 内的变量与导入会保留）"},"timeoutSeconds":{"type":"integer","minimum":1,"maximum":%d,"description":"执行超时秒数，默认 %d"}},"required":["code"]}
                """.formatted(properties.maxTimeoutSeconds(), properties.defaultTimeoutSeconds()).trim();
        return List.of(new ToolDescriptor(
                TOOL_PYTHON_RUN,
                "在隔离的 Python 容器中执行代码并返回 stdout/stderr 与异常信息（按 Run 复用环境，执行前需要用户确认，输出过长会截断）",
                schema,
                false, false, EXTENSION_ID));
    }

    @Override
    public ToolResult invoke(String toolName, String argumentsJson) {
        return new ToolResult(null, "该工具需要 Run 上下文", true, List.of());
    }

    @Override
    public ToolResult invoke(String toolName, String argumentsJson, ToolInvocationContext context) {
        if (context == null) {
            return new ToolResult(null, "该工具需要 Run 上下文", true, List.of());
        }
        if (!available(context.workspaceId())) {
            return new ToolResult(context.toolCallId(), "代码执行模块未启用", true, List.of());
        }
        if (!TOOL_PYTHON_RUN.equals(toolName)) {
            return new ToolResult(context.toolCallId(), "未知工具：" + toolName, true, List.of());
        }
        try {
            JsonNode args = argumentsJson == null || argumentsJson.isBlank()
                    ? Json.mapper().createObjectNode()
                    : Json.mapper().readTree(argumentsJson);
            String code = args.path("code").asText("");
            if (code.isBlank()) {
                return new ToolResult(context.toolCallId(), "code 不能为空", true, List.of());
            }
            if (code.length() > MAX_CODE_CHARS) {
                return new ToolResult(context.toolCallId(), "代码过长（最多 " + MAX_CODE_CHARS + " 字符）", true, List.of());
            }
            int timeout = parseTimeout(args.path("timeoutSeconds"));
            CodeSandboxRuntime.ExecutionResult result = runtime.execute(new CodeSandboxRuntime.ExecutionRequest(
                    context.workspaceId(), context.sessionId() == null ? 0L : context.sessionId(),
                    context.runId(), code, timeout, properties.maxOutputChars()));
            boolean error = result.timedOut() || result.errorType() != null || result.errorMessage() != null;
            return new ToolResult(context.toolCallId(), formatResult(result), error, List.of());
        } catch (Exception e) {
            log.warn("代码执行工具失败：{}", e.getMessage());
            return new ToolResult(context.toolCallId(),
                    "代码执行失败：" + Texts.truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 500),
                    true, List.of());
        }
    }

    private int parseTimeout(JsonNode node) {
        int fallback = properties.defaultTimeoutSeconds();
        int timeout = fallback;
        if (node != null && node.isNumber()) {
            timeout = node.asInt();
        } else if (node != null && node.isTextual()) {
            try {
                timeout = Integer.parseInt(node.asText().trim());
            } catch (NumberFormatException ignored) {
                timeout = fallback;
            }
        }
        return Math.max(1, Math.min(timeout, properties.maxTimeoutSeconds()));
    }

    private static String formatResult(CodeSandboxRuntime.ExecutionResult result) {
        StringBuilder out = new StringBuilder();
        appendSection(out, "stdout", result.stdout(), result.stdoutTruncated());
        appendSection(out, "stderr", result.stderr(), result.stderrTruncated());
        if (result.errorType() != null || result.errorMessage() != null) {
            out.append("error: ").append(result.errorType() == null ? "Error" : result.errorType());
            if (result.errorMessage() != null && !result.errorMessage().isBlank()) {
                out.append(": ").append(result.errorMessage());
            }
            out.append('\n');
        } else if (result.timedOut()) {
            out.append("error: ").append(result.errorMessage() == null ? "代码执行超时" : result.errorMessage()).append('\n');
        }
        if (out.length() == 0) {
            return "(无输出)";
        }
        return out.toString().strip();
    }

    private static void appendSection(StringBuilder out, String label, String text, boolean truncated) {
        if (text == null || text.isEmpty()) {
            return;
        }
        out.append(label).append(":\n").append(text);
        if (!text.endsWith("\n")) {
            out.append('\n');
        }
        if (truncated) {
            out.append("（").append(label).append(" 已截断）\n");
        }
    }
}
