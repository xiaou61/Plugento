package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobHandler;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayClient;
import io.github.xiaou61.plugento.kernel.api.mcp.McpTaskRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpTaskView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * MCP Tasks 扩展（io.modelcontextprotocol/tasks）轮询处理器（ADR-0100）：把网关返回的 task 句柄映射到后台任务中心，
 * 由任务中心按退避重试轮询 tasks/get；未到终态时抛异常触发重试，完成/失败/取消后结束；input_required 记录后交由上游流程补充。
 */
@Component
@ConditionalOnProperty(prefix = "plugento.mcp-gateway", name = "enabled", havingValue = "true")
public class McpTaskPollHandler implements BackgroundJobHandler {

    public static final String JOB_TYPE = "MCP_TASK_POLL";

    private static final Logger log = LoggerFactory.getLogger(McpTaskPollHandler.class);

    private final McpGatewayClient gatewayClient;

    public McpTaskPollHandler(McpGatewayClient gatewayClient) {
        this.gatewayClient = gatewayClient;
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public void execute(Context context) throws Exception {
        JsonNode payload = Utils.jsonMapper().readTree(context.payloadJson() == null ? "{}" : context.payloadJson());
        String serverRef = payload.path("serverRef").asText("");
        String taskId = payload.path("taskId").asText("");
        if (serverRef.isBlank() || taskId.isBlank()) {
            throw new IllegalStateException("MCP 任务轮询负载缺少 serverRef 或 taskId");
        }
        long runId = payload.path("runId").asLong(0);
        Long userId = payload.hasNonNull("userId") && payload.path("userId").asLong(0) > 0
                ? payload.path("userId").asLong() : null;
        McpTaskView view = gatewayClient.getTask(new McpTaskRequest(
                serverRef, taskId, null, context.workspaceId(), runId, userId, null, null));
        if (view.inputRequired()) {
            log.info("MCP 任务 {} 等待用户输入（input_required），轮询结束", taskId);
            return;
        }
        if (!view.terminal()) {
            throw new IllegalStateException("MCP 任务 " + taskId + " 仍在执行（状态 " + view.status() + "）");
        }
        if ("failed".equals(view.status()) || view.error()) {
            throw new IllegalStateException("MCP 任务 " + taskId + " 失败："
                    + Utils.truncate(view.errorMessage().isBlank() ? view.content() : view.errorMessage(), 500));
        }
        log.info("MCP 任务 {} 已完成（{}）：{}", taskId, view.status(), Utils.truncate(view.content(), 200));
    }
}
