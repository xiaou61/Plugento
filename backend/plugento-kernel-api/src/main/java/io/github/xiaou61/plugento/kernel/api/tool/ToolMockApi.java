package io.github.xiaou61.plugento.kernel.api.tool;

import java.util.List;

/**
 * 评测模拟环境端口（ADR-0106）：按会话注册 mock 工具与 mock HTTP 响应，仅对该会话内的 Run 生效。
 * 评测中心在每个用例的临时会话上注册模拟配置，Run 结束后清理，不影响生产流量。
 */
public interface ToolMockApi {

    /** 模拟工具的一条响应：output 为返回内容，error 为 true 时按工具失败处理（计入无效工具错误率）。 */
    record MockResponse(String output, boolean error) {}

    /** 模拟工具：与真实工具同形（名称/描述/入参 schema），按调用次数依次取 responses（超出后重复最后一条）。 */
    record MockTool(String name, String description, String inputSchemaJson, boolean readOnly,
            List<MockResponse> responses) {
        public MockTool {
            responses = responses == null ? List.of() : List.copyOf(responses);
        }
    }

    /** 模拟 HTTP 响应：match 为 URL 子串（空匹配全部），调用模拟工具 http_request 时按顺序匹配。 */
    record MockHttpResponse(String match, int status, String body) {}

    record MockConfig(List<MockTool> tools, List<MockHttpResponse> http) {
        public MockConfig {
            tools = tools == null ? List.of() : List.copyOf(tools);
            http = http == null ? List.of() : List.copyOf(http);
        }

        public boolean isEmpty() {
            return tools.isEmpty() && http.isEmpty();
        }
    }

    /** 模拟工具 http_request 的保留名（配置了 http 响应时自动暴露给该会话内的 Run）。 */
    String HTTP_TOOL_NAME = "http_request";

    void registerSession(long sessionId, MockConfig config);

    void clearSession(long sessionId);
}
