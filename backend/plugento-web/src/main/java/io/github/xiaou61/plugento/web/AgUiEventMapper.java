package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.kernel.api.chat.RunStreamEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把 Plugento Run SSE 事件映射为 AG-UI 兼容事件（ADR-0101）：
 * run started / text message / thinking / tool call / state snapshot / custom / run finished。
 * 一次 Run 的映射实例有状态（消息是否已开口、工具调用 id 映射与去重），每个流独立创建。
 */
public class AgUiEventMapper {

    private final String threadId;
    private final String runId;
    private final String messageId;
    private boolean messageOpen;
    private boolean thinkingOpen;
    private final Map<String, String> toolIdByStep = new HashMap<>();
    private final Set<String> startedTools = new HashSet<>();
    private final Set<String> finishedTools = new HashSet<>();

    public AgUiEventMapper(String threadId, String runId) {
        this.threadId = threadId;
        this.runId = runId;
        this.messageId = "msg-" + runId;
    }

    public String threadId() {
        return threadId;
    }

    public String runId() {
        return runId;
    }

    /** 流的首帧（AG-UI RUN_STARTED）；内部 run.started 事件随后到达时忽略，避免重复。 */
    public Map<String, Object> started() {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "RUN_STARTED");
        event.put("threadId", threadId);
        event.put("runId", runId);
        return event;
    }

    public List<Map<String, Object>> map(RunStreamEvent event) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (event == null || event.type() == null) {
            return out;
        }
        Map<String, Object> data = event.data() == null ? Map.of() : event.data();
        switch (event.type()) {
            case "run.started" -> {
                // RUN_STARTED 已在流开始时发出
            }
            case "thought.delta" -> {
                String text = text(data.get("text"));
                if (!text.isEmpty()) {
                    if (!thinkingOpen) {
                        thinkingOpen = true;
                        out.add(event("THINKING_START", Map.of("title", "思考")));
                    }
                    out.add(event("THINKING_TEXT_MESSAGE_CONTENT", Map.of("delta", text)));
                }
            }
            case "message.delta" -> {
                String text = text(data.get("text"));
                if (!text.isEmpty()) {
                    closeThinking(out);
                    if (!messageOpen) {
                        messageOpen = true;
                        out.add(event("TEXT_MESSAGE_START", Map.of("messageId", messageId, "role", "assistant")));
                    }
                    out.add(event("TEXT_MESSAGE_CONTENT", Map.of("messageId", messageId, "delta", text)));
                }
            }
            case "message.done" -> {
                String full = text(data.get("text"));
                closeThinking(out);
                if (!messageOpen && !full.isEmpty()) {
                    messageOpen = true;
                    out.add(event("TEXT_MESSAGE_START", Map.of("messageId", messageId, "role", "assistant")));
                    out.add(event("TEXT_MESSAGE_CONTENT", Map.of("messageId", messageId, "delta", full)));
                }
                closeMessage(out);
            }
            case "plan.updated" -> {
                Map<String, Object> snapshot = new LinkedHashMap<>();
                snapshot.put("plan", data.get("entries") == null ? List.of() : data.get("entries"));
                out.add(event("STATE_SNAPSHOT", Map.of("snapshot", snapshot)));
            }
            case "tool.started" -> {
                String toolCallId = resolveToolCallId(data, true);
                if (startedTools.add(toolCallId)) {
                    String toolName = text(data.get("toolName"));
                    if (toolName.isEmpty()) {
                        toolName = "tool";
                    }
                    out.add(event("TOOL_CALL_START", ordered(
                            "toolCallId", toolCallId,
                            "toolCallName", toolName,
                            "parentMessageId", messageId)));
                    String args = text(data.get("argumentsJson"));
                    out.add(event("TOOL_CALL_ARGS", ordered("toolCallId", toolCallId, "delta", args.isEmpty() ? "{}" : args)));
                    out.add(event("TOOL_CALL_END", Map.of("toolCallId", toolCallId)));
                }
            }
            case "tool.finished" -> {
                String toolCallId = resolveToolCallId(data, false);
                if (toolCallId != null && finishedTools.add(toolCallId)) {
                    boolean error = Boolean.TRUE.equals(data.get("error"));
                    String output = text(data.get("output"));
                    if (output.isEmpty() && error) {
                        output = "工具执行失败";
                    }
                    out.add(event("TOOL_CALL_RESULT", ordered(
                            "messageId", "tool-" + toolCallId,
                            "toolCallId", toolCallId,
                            "content", output,
                            "role", "tool")));
                }
            }
            case "confirmation.required" -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("stepId", data.get("stepId"));
                value.put("toolName", data.get("toolName"));
                value.put("argumentsJson", data.get("argumentsJson"));
                out.add(event("CUSTOM", ordered("name", "plugento.confirmation.required", "value", value)));
            }
            case "artifact.created" -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("fileId", data.get("fileId"));
                value.put("name", data.get("name"));
                value.put("mimeType", data.get("mimeType"));
                value.put("size", data.get("size"));
                out.add(event("CUSTOM", ordered("name", "plugento.artifact.created", "value", value)));
            }
            case "notice" -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("kind", data.get("kind"));
                value.put("message", data.get("message"));
                out.add(event("CUSTOM", ordered("name", "plugento.notice", "value", value)));
            }
            case "error" -> {
                String message = text(data.get("message"));
                out.add(event("RUN_ERROR", Map.of("message", message.isEmpty() ? "运行失败" : message)));
            }
            case "run.finished" -> {
                closeThinking(out);
                closeMessage(out);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("status", text(data.get("status")));
                out.add(event("RUN_FINISHED", ordered(
                        "threadId", threadId, "runId", runId, "result", result)));
            }
            default -> {
                // 未知事件不映射，保持向前兼容
            }
        }
        return out;
    }

    private String resolveToolCallId(Map<String, Object> data, boolean creating) {
        String direct = text(data.get("toolCallId"));
        String stepKey = data.get("stepId") == null ? "" : String.valueOf(data.get("stepId"));
        if (!direct.isEmpty()) {
            if (!stepKey.isEmpty()) {
                toolIdByStep.putIfAbsent(stepKey, direct);
            }
            return direct;
        }
        if (!stepKey.isEmpty()) {
            String existing = toolIdByStep.get(stepKey);
            if (existing != null) {
                return existing;
            }
            String generated = "step-" + stepKey;
            if (creating) {
                toolIdByStep.put(stepKey, generated);
            }
            return generated;
        }
        return creating ? "tool-" + Math.abs(System.identityHashCode(data)) : null;
    }

    private void closeThinking(List<Map<String, Object>> out) {
        if (thinkingOpen) {
            thinkingOpen = false;
            out.add(event("THINKING_END", Map.of()));
        }
    }

    private void closeMessage(List<Map<String, Object>> out) {
        if (messageOpen) {
            messageOpen = false;
            out.add(event("TEXT_MESSAGE_END", Map.of("messageId", messageId)));
        }
    }

    private static Map<String, Object> event(String type, Map<String, Object> fields) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        event.putAll(fields);
        return event;
    }

    private static Map<String, Object> ordered(String k1, Object v1, String k2, Object v2) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(k1, v1);
        map.put(k2, v2);
        return map;
    }

    private static Map<String, Object> ordered(String k1, Object v1, String k2, Object v2, String k3, Object v3) {
        Map<String, Object> map = ordered(k1, v1, k2, v2);
        map.put(k3, v3);
        return map;
    }

    private static Map<String, Object> ordered(String k1, Object v1, String k2, Object v2, String k3, Object v3,
            String k4, Object v4) {
        Map<String, Object> map = ordered(k1, v1, k2, v2, k3, v3);
        map.put(k4, v4);
        return map;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
