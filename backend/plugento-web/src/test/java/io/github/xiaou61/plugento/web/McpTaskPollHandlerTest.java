package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobHandler;
import io.github.xiaou61.plugento.kernel.api.mcp.McpCallResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayCallRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayClient;
import io.github.xiaou61.plugento.kernel.api.mcp.McpTaskRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpTaskView;
import io.github.xiaou61.plugento.kernel.api.mcp.McpToolDefinition;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpTaskPollHandlerTest {

    private static final class StubClient implements McpGatewayClient {
        final AtomicReference<McpTaskRequest> lastTaskRequest = new AtomicReference<>();
        McpTaskView view;

        @Override
        public List<McpToolDefinition> listTools(String serverRef) {
            return List.of();
        }

        @Override
        public McpCallResult callTool(McpGatewayCallRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public McpTaskView getTask(McpTaskRequest request) {
            lastTaskRequest.set(request);
            return view;
        }
    }

    private static BackgroundJobHandler.Context context() {
        return new BackgroundJobHandler.Context(1L, 3L, McpTaskPollHandler.JOB_TYPE,
                "{\"serverRef\":\"srv\",\"taskId\":\"t-1\",\"runId\":55,\"userId\":9}", 1);
    }

    @Test
    @DisplayName("MCP 任务轮询：working 抛异常触发退避重试，completed 结束，failed 抛异常，input_required 记录后结束")
    void pollsTaskStates() throws Exception {
        StubClient client = new StubClient();
        McpTaskPollHandler handler = new McpTaskPollHandler(client);

        client.view = new McpTaskView("t-1", "working", "执行中", "", "", "", "", false, "");
        assertThatThrownBy(() -> handler.execute(context())).hasMessageContaining("仍在执行");
        McpTaskRequest request = client.lastTaskRequest.get();
        assertThat(request.serverRef()).isEqualTo("srv");
        assertThat(request.taskId()).isEqualTo("t-1");
        assertThat(request.workspaceId()).isEqualTo(3L);
        assertThat(request.runId()).isEqualTo(55L);
        assertThat(request.userId()).isEqualTo(9L);

        client.view = new McpTaskView("t-1", "completed", "完成", "", "{}", "task-done", "{}", false, "");
        handler.execute(context());

        client.view = new McpTaskView("t-1", "failed", "失败", "", "", "", "", true, "boom");
        assertThatThrownBy(() -> handler.execute(context())).hasMessageContaining("boom");

        client.view = new McpTaskView("t-1", "input_required", "等待确认", "{}", "", "", "", false, "");
        handler.execute(context());
    }
}
