package io.github.xiaou61.plugento.kernel.api.harness;

import java.util.List;

/** HarnessEngine 输出给内核的归一化事件；SSE、会话事件流与前端只认这一套模型。 */
public sealed interface HarnessEvent {

    record TextDelta(String text) implements HarnessEvent {}

    /** Agent 思考过程增量（如 ACP agent_thought_chunk），与最终回答分开沉淀。 */
    record ThoughtDelta(String text) implements HarnessEvent {}

    record PlanEntry(String content, String priority, String status) {}

    record PlanUpdated(List<PlanEntry> entries) implements HarnessEvent {
        public PlanUpdated {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    /** 运行期面向用户的提示（会话恢复/降级、外部确认等），会持久化到会话事件流。 */
    record Notice(String kind, String message) implements HarnessEvent {}

    record MessageDone(String text) implements HarnessEvent {}

    record Usage(int promptTokens, int completionTokens) implements HarnessEvent {}

    record ToolRequested(String toolCallId, String toolName, String argumentsJson) implements HarnessEvent {}

    record ToolFinished(String toolCallId, boolean error, String output) implements HarnessEvent {
        public ToolFinished(String toolCallId, boolean error) {
            this(toolCallId, error, null);
        }
    }

    record RunCompleted(String finalText) implements HarnessEvent {}

    record RunFailed(String errorMessage) implements HarnessEvent {}
}
