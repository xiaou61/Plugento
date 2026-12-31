package io.github.xiaou61.plugento.kernel.api.tool;

import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import java.util.List;

/** 内核提供给 Harness 的工具回调：策略判定、人工确认、run_steps 落库、产物登记都在这里。 */
public interface ToolGateway {

    ToolResult invoke(String runId, String workspaceId, ToolCall call);

    /** UI 发起工具调用的结果：confirmationRequired 表示需用户确认后再以 confirmed=true 调用（ADR-0101）。 */
    record UiToolOutcome(boolean confirmationRequired, ToolResult result) {}

    /**
     * UI（MCP App / A2UI 交互界面）发起的工具调用（ADR-0101）：不依附 Run，但同样经过工具注册表解析、
     * 参数校验、确认策略、输出护栏、不可信边界与审计；由调用方（McpAppController）落 @AuditAction。
     */
    default UiToolOutcome invokeUiTool(long workspaceId, Long sessionId, Long userId, ToolCall call,
            boolean userConfirmed) {
        return new UiToolOutcome(false, new ToolResult(call == null ? null : call.id(),
                "当前环境不支持 UI 发起的工具调用", true, List.of()));
    }

    /**
     * 渐进披露（ADR-0035）：本 Run 经 tool_search / tool_describe 已披露给模型的工具（完整描述），
     * Harness 每步构造模型请求时与初始工具清单按 name 去重合并；未启用/未披露时返回空列表。
     */
    default List<ToolDescriptor> disclosedTools(String runId, String workspaceId) {
        return List.of();
    }

    /**
     * 执行链路加速（ADR-0097）：该工具调用是否可与同轮其他只读工具并行执行。
     * 默认 false（一律串行）；内核实现仅对「只读、非 community 信任等级、无需人工确认」的工具返回 true，
     * 写操作与需要确认的调用始终串行，避免并发修改或确认卡乱序。
     */
    default boolean canRunInParallel(String runId, String workspaceId, ToolCall call) {
        return false;
    }
}
