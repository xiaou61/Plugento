package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.chat.RunStreamEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AgUiEventMapperTest {

    private static List<String> types(List<Map<String, Object>> events) {
        return events.stream().map(event -> String.valueOf(event.get("type"))).toList();
    }

    @Test
    @DisplayName("AG-UI 映射：run started、思考、文本流、计划状态与 finished")
    void mapsTextAndThinking() {
        AgUiEventMapper mapper = new AgUiEventMapper("thread-1", "run-7");
        assertThat(mapper.started()).containsEntry("type", "RUN_STARTED")
                .containsEntry("threadId", "thread-1").containsEntry("runId", "run-7");

        List<Map<String, Object>> out = new ArrayList<>();
        out.addAll(mapper.map(new RunStreamEvent(1, "run.started", Map.of("runId", 7))));
        out.addAll(mapper.map(new RunStreamEvent(2, "thought.delta", Map.of("text", "先想"))));
        out.addAll(mapper.map(new RunStreamEvent(3, "thought.delta", Map.of("text", "一想"))));
        out.addAll(mapper.map(new RunStreamEvent(4, "message.delta", Map.of("text", "你好"))));
        out.addAll(mapper.map(new RunStreamEvent(5, "message.delta", Map.of("text", "，世界"))));
        out.addAll(mapper.map(new RunStreamEvent(6, "plan.updated", Map.of("entries", List.of(Map.of("content", "步骤一"))))));
        out.addAll(mapper.map(new RunStreamEvent(7, "message.done", Map.of("text", "你好，世界"))));
        out.addAll(mapper.map(new RunStreamEvent(8, "run.finished", Map.of("runId", 7, "status", "COMPLETED"))));

        assertThat(types(out)).containsExactly(
                "THINKING_START", "THINKING_TEXT_MESSAGE_CONTENT", "THINKING_TEXT_MESSAGE_CONTENT",
                "THINKING_END", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_CONTENT",
                "STATE_SNAPSHOT", "TEXT_MESSAGE_END", "RUN_FINISHED");
        assertThat(out.get(4)).containsEntry("messageId", "msg-run-7").containsEntry("role", "assistant");
        assertThat(out.get(5)).containsEntry("delta", "你好");
        assertThat(out.get(7).get("snapshot")).isEqualTo(Map.of("plan", List.of(Map.of("content", "步骤一"))));
        assertThat(out.get(9)).containsEntry("threadId", "thread-1").containsEntry("runId", "run-7");
    }

    @Test
    @DisplayName("AG-UI 映射：工具调用去重、结果、确认/通知/产物自定义事件与错误")
    void mapsToolCallsAndCustomEvents() {
        AgUiEventMapper mapper = new AgUiEventMapper("t", "r");
        List<Map<String, Object>> out = new ArrayList<>();
        out.addAll(mapper.map(new RunStreamEvent(1, "tool.started",
                Map.of("stepId", 3, "toolCallId", "call_a", "toolName", "mcp__demo__dashboard", "argumentsJson", "{\"x\":1}"))));
        // 同一工具调用的重复 started（ToolGateway 与 Harness 双发）不重复产出事件
        out.addAll(mapper.map(new RunStreamEvent(2, "tool.started",
                Map.of("stepId", 9, "toolCallId", "call_a", "toolName", "mcp__demo__dashboard", "argumentsJson", "{\"x\":1}"))));
        out.addAll(mapper.map(new RunStreamEvent(3, "tool.finished",
                Map.of("stepId", 3, "toolCallId", "call_a", "error", false, "output", "ok"))));
        out.addAll(mapper.map(new RunStreamEvent(4, "confirmation.required",
                Map.of("stepId", 4, "toolName", "demo__write", "argumentsJson", "{}"))));
        out.addAll(mapper.map(new RunStreamEvent(5, "artifact.created", Map.of("fileId", 1, "name", "a.xlsx"))));
        out.addAll(mapper.map(new RunStreamEvent(6, "notice", Map.of("kind", "info", "message", "提示"))));
        out.addAll(mapper.map(new RunStreamEvent(7, "error", Map.of("message", "模型失败"))));
        out.addAll(mapper.map(new RunStreamEvent(8, "run.finished", Map.of("runId", 7, "status", "FAILED"))));

        assertThat(types(out)).containsExactly(
                "TOOL_CALL_START", "TOOL_CALL_ARGS", "TOOL_CALL_END", "TOOL_CALL_RESULT",
                "CUSTOM", "CUSTOM", "CUSTOM", "RUN_ERROR", "RUN_FINISHED");
        assertThat(out.get(0)).containsEntry("toolCallId", "call_a").containsEntry("toolCallName", "mcp__demo__dashboard");
        assertThat(out.get(1)).containsEntry("delta", "{\"x\":1}");
        assertThat(out.get(3)).containsEntry("toolCallId", "call_a").containsEntry("content", "ok")
                .containsEntry("role", "tool").containsEntry("messageId", "tool-call_a");
        assertThat(out.get(4)).containsEntry("name", "plugento.confirmation.required");
        assertThat(out.get(5)).containsEntry("name", "plugento.artifact.created");
        assertThat(out.get(6)).containsEntry("name", "plugento.notice");
        assertThat(out.get(7)).containsEntry("message", "模型失败");
        assertThat(out.get(8).get("result")).isEqualTo(Map.of("status", "FAILED"));
    }

    @Test
    @DisplayName("AG-UI 映射：无 toolCallId 时按 stepId 生成稳定 id；仅有 final text 时补齐文本消息")
    void fallsBackToStepIdsAndFinalText() {
        AgUiEventMapper mapper = new AgUiEventMapper("t", "r");
        List<Map<String, Object>> out = new ArrayList<>();
        out.addAll(mapper.map(new RunStreamEvent(1, "tool.started", Map.of("stepId", 5, "toolName", "demo__read"))));
        out.addAll(mapper.map(new RunStreamEvent(2, "tool.finished", Map.of("stepId", 5, "error", true))));
        out.addAll(mapper.map(new RunStreamEvent(3, "message.done", Map.of("text", "最终回答"))));
        out.addAll(mapper.map(new RunStreamEvent(4, "run.finished", Map.of("status", "COMPLETED"))));

        assertThat(types(out)).containsExactly(
                "TOOL_CALL_START", "TOOL_CALL_ARGS", "TOOL_CALL_END", "TOOL_CALL_RESULT",
                "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "RUN_FINISHED");
        assertThat(out.get(0)).containsEntry("toolCallId", "step-5");
        assertThat(out.get(3)).containsEntry("content", "工具执行失败");
        assertThat(out.get(5)).containsEntry("delta", "最终回答");
    }
}
