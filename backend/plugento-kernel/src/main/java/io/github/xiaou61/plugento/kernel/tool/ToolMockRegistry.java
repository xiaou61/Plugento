package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.tool.ToolMockApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 评测模拟环境注册表（ADR-0106）：按会话保存 mock 工具与 mock HTTP 响应，供 ChatService 暴露工具描述、
 * ToolGatewayImpl 在真实工具解析前拦截返回。仅评测临时会话注册，不影响其他会话与生产流量。
 */
@Component
public class ToolMockRegistry implements ToolMockApi {

    private static final String HTTP_SCHEMA = """
            {"type":"object","properties":{"method":{"type":"string","description":"HTTP 方法，默认 GET"},"url":{"type":"string","description":"请求 URL"},"body":{"type":"string","description":"请求体"}},"required":["url"]}""";

    private final Map<Long, SessionState> sessions = new ConcurrentHashMap<>();

    private static final class SessionState {
        private final MockConfig config;
        private final Map<String, AtomicInteger> counters = new ConcurrentHashMap<>();

        private SessionState(MockConfig config) {
            this.config = config;
        }
    }

    @Override
    public void registerSession(long sessionId, MockConfig config) {
        if (config == null || config.isEmpty()) {
            sessions.remove(sessionId);
            return;
        }
        sessions.put(sessionId, new SessionState(config));
    }

    @Override
    public void clearSession(long sessionId) {
        sessions.remove(sessionId);
    }

    /** 该会话内额外暴露给模型的模拟工具描述（含配置了 HTTP 响应时的 http_request）。 */
    public List<ToolDescriptor> descriptors(long sessionId) {
        SessionState state = sessions.get(sessionId);
        if (state == null) {
            return List.of();
        }
        List<ToolDescriptor> out = new ArrayList<>();
        boolean hasHttpTool = false;
        for (MockTool tool : state.config.tools()) {
            if (tool == null || tool.name() == null || tool.name().isBlank()) {
                continue;
            }
            if (HTTP_TOOL_NAME.equals(tool.name())) {
                hasHttpTool = true;
            }
            String description = tool.description() == null || tool.description().isBlank()
                    ? "模拟工具（评测 mock 环境）" : tool.description();
            String schema = tool.inputSchemaJson() == null || tool.inputSchemaJson().isBlank()
                    ? "{}" : tool.inputSchemaJson();
            out.add(new ToolDescriptor(tool.name(), description, schema, tool.readOnly(), false, "mock-eval"));
        }
        if (!state.config.http().isEmpty() && !hasHttpTool) {
            out.add(new ToolDescriptor(HTTP_TOOL_NAME, "模拟 HTTP 请求（评测 mock 环境，按配置返回响应）",
                    HTTP_SCHEMA, true, false, "mock-eval"));
        }
        return out;
    }

    /** 尝试按会话模拟配置应答；未命中该会话的 mock 配置时返回 null，继续走真实工具链路。 */
    public ToolResult tryInvoke(long sessionId, ToolCall call) {
        SessionState state = sessions.get(sessionId);
        if (state == null || call == null || call.name() == null) {
            return null;
        }
        for (MockTool tool : state.config.tools()) {
            if (tool == null || !call.name().equals(tool.name())) {
                continue;
            }
            List<MockResponse> responses = tool.responses();
            if (responses.isEmpty()) {
                return new ToolResult(call.id(), "", false, List.of());
            }
            int index = state.counters.computeIfAbsent(tool.name(), key -> new AtomicInteger()).getAndIncrement();
            MockResponse response = responses.get(Math.min(index, responses.size() - 1));
            return new ToolResult(call.id(), response.output() == null ? "" : response.output(),
                    response.error(), List.of());
        }
        if (HTTP_TOOL_NAME.equals(call.name()) && !state.config.http().isEmpty()) {
            return invokeHttp(state.config, call);
        }
        return null;
    }

    private static ToolResult invokeHttp(MockConfig config, ToolCall call) {
        String url = extractUrl(call.argumentsJson());
        for (MockHttpResponse response : config.http()) {
            String match = response.match();
            if (match == null || match.isBlank() || url.contains(match)) {
                String body = response.body() == null ? "" : response.body();
                return new ToolResult(call.id(), "HTTP " + response.status() + "\n" + body,
                        response.status() >= 400, List.of());
            }
        }
        return new ToolResult(call.id(), "HTTP 404\n未匹配到模拟 HTTP 响应：url=" + url, true, List.of());
    }

    private static String extractUrl(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return "";
        }
        try {
            JsonNode node = Utils.jsonMapper().readTree(argumentsJson);
            JsonNode url = node == null ? null : node.get("url");
            return url == null || url.isNull() ? "" : url.asText("");
        } catch (Exception e) {
            return argumentsJson;
        }
    }
}
