package io.github.xiaou61.plugento.kernel.api.tool;

import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import java.util.List;

/** 内核提供给 Harness 的工具回调：策略判定、人工确认、run_steps 落库、产物登记都在这里。 */
public interface ToolGateway {

    ToolResult invoke(String runId, String workspaceId, ToolCall call);

    /**
     * 渐进披露（ADR-0035）：本 Run 经 tool_search / tool_describe 已披露给模型的工具（完整描述），
     * Harness 每步构造模型请求时与初始工具清单按 name 去重合并；未启用/未披露时返回空列表。
     */
    default List<ToolDescriptor> disclosedTools(String runId, String workspaceId) {
        return List.of();
    }
}
