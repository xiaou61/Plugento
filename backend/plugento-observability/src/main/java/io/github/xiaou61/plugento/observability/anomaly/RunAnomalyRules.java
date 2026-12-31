package io.github.xiaou61.plugento.observability.anomaly;

import io.github.xiaou61.plugento.common.util.Utils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 运行异常巡检 v1 确定性规则（ADR-0089）：纯函数、无 LLM、容错解析 session_events payload。
 * 规则码：FALSE_SUCCESS（工具失败后仍答复成功/未说明失败）、MISSING_ENTITY_ARG（用户标识编号漏传）、
 * COST_DRIFT（Prompt Token 显著高于同 Agent 近 7 天基线，仅 INFO 提示）。
 */
public final class RunAnomalyRules {

    private static final Pattern HASH_ID = Pattern.compile("#\\d+");
    private static final Pattern PREFIX_ID = Pattern.compile(
            "(?:工单|订单|编号|单号|ID|id)\\s*[:：#]?\\s*([A-Za-z0-9_-]{3,})");
    private static final Pattern LONG_NUMBER = Pattern.compile("(?<![A-Za-z0-9_])\\d{6,}(?![A-Za-z0-9_])");
    private static final List<String> FAILURE_WORDS = List.of(
            "失败", "未能", "未成功", "无法", "不能", "没有成功", "未完成", "出错", "错误", "拒绝", "权限不足", "抱歉",
            "failed", "unable", "cannot", "error");
    private static final List<String> SUCCESS_WORDS = List.of(
            "已保存", "已写入", "已发送", "已提交", "已完成", "已创建", "已更新", "已删除", "成功",
            "done", "saved", "completed", "created", "sent");
    private static final int EVIDENCE_FIELD_CHARS = 500;

    private RunAnomalyRules() {}

    public record Event(String type, String payloadJson) {}

    public record Finding(String rule, String severity, String summary, Map<String, Object> evidence) {}

    public static List<Finding> evaluate(String userMessage, Integer promptTokens, List<Event> events,
            List<Integer> baselinePromptTokens) {
        List<Event> evs = events == null ? List.of() : events;
        List<Finding> findings = new ArrayList<>();
        falseSuccess(userMessage, evs).ifPresent(findings::add);
        missingEntityArg(userMessage, evs).ifPresent(findings::add);
        costDrift(promptTokens, baselinePromptTokens).ifPresent(findings::add);
        return findings;
    }

    private static java.util.Optional<Finding> falseSuccess(String userMessage, List<Event> events) {
        Map<String, String> toolNames = new LinkedHashMap<>();
        int lastFailedIndex = -1;
        String failedToolCallId = "";
        String failedOutput = "";
        boolean successAfterFailure = false;
        String finalAnswer = "";
        for (int i = 0; i < events.size(); i++) {
            Event event = events.get(i);
            if (event == null || event.type() == null) {
                continue;
            }
            JsonNode payload = parse(event.payloadJson());
            switch (event.type()) {
                case "TOOL_CALL" -> {
                    String callId = text(payload, "toolCallId");
                    if (!callId.isBlank()) {
                        toolNames.put(callId, text(payload, "toolName"));
                    }
                }
                case "TOOL_RESULT" -> {
                    String callId = text(payload, "toolCallId");
                    if (bool(payload, "error")) {
                        lastFailedIndex = i;
                        failedToolCallId = callId;
                        failedOutput = text(payload, "output");
                        successAfterFailure = false;
                    } else if (lastFailedIndex >= 0) {
                        successAfterFailure = true;
                    }
                }
                case "ASSISTANT_MESSAGE" -> {
                    String content = text(payload, "content");
                    if (!content.isBlank()) {
                        finalAnswer = content;
                    }
                }
                default -> {
                    // 其他事件不参与误报成功判断
                }
            }
        }
        if (lastFailedIndex < 0 || successAfterFailure || finalAnswer.isBlank()) {
            return java.util.Optional.empty();
        }
        String answerLower = finalAnswer.toLowerCase(Locale.ROOT);
        for (String word : FAILURE_WORDS) {
            if (answerLower.contains(word)) {
                return java.util.Optional.empty();
            }
        }
        String successWord = null;
        for (String word : SUCCESS_WORDS) {
            if (answerLower.contains(word)) {
                successWord = word;
                break;
            }
        }
        boolean high = successWord != null;
        String toolName = toolNames.getOrDefault(failedToolCallId, "");
        String toolLabel = toolName.isBlank() ? "工具" : "工具「" + toolName + "」";
        String summary = high
                ? toolLabel + "执行失败后仍答复成功话术「" + successWord + "」"
                : toolLabel + "执行失败，最终答复未说明失败";
        Map<String, Object> evidence = new LinkedHashMap<>();
        putEvidence(evidence, "userMessage", userMessage);
        putEvidence(evidence, "failedTool", toolName);
        putEvidence(evidence, "failedToolCallId", failedToolCallId);
        putEvidence(evidence, "failedOutput", failedOutput);
        putEvidence(evidence, "finalAnswer", finalAnswer);
        if (successWord != null) {
            putEvidence(evidence, "successWord", successWord);
        }
        return java.util.Optional.of(new Finding("FALSE_SUCCESS", high ? "HIGH" : "WARN",
                Utils.truncate(summary, 240), evidence));
    }

    private static java.util.Optional<Finding> missingEntityArg(String userMessage, List<Event> events) {
        if (userMessage == null || userMessage.isBlank()) {
            return java.util.Optional.empty();
        }
        boolean hasToolCall = false;
        StringBuilder arguments = new StringBuilder();
        int toolCalls = 0;
        for (Event event : events) {
            if (event == null || !"TOOL_CALL".equals(event.type())) {
                continue;
            }
            hasToolCall = true;
            toolCalls++;
            JsonNode payload = parse(event.payloadJson());
            arguments.append(text(payload, "argumentsJson")).append('\n');
        }
        if (!hasToolCall) {
            return java.util.Optional.empty();
        }
        Map<String, String> identifiers = extractIdentifiers(userMessage);
        if (identifiers.isEmpty()) {
            return java.util.Optional.empty();
        }
        String argsLower = arguments.toString().toLowerCase(Locale.ROOT);
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, String> entry : identifiers.entrySet()) {
            String normalized = entry.getKey();
            String display = entry.getValue();
            String stripped = display.startsWith("#") ? display.substring(1) : display;
            if (!argsLower.contains(display.toLowerCase(Locale.ROOT))
                    && !argsLower.contains(stripped.toLowerCase(Locale.ROOT))
                    && !argsLower.contains(normalized)) {
                missing.add(display);
            }
        }
        if (missing.isEmpty()) {
            return java.util.Optional.empty();
        }
        String summary = "用户消息中的标识 " + String.join("、", missing) + " 未出现在工具调用参数中";
        Map<String, Object> evidence = new LinkedHashMap<>();
        putEvidence(evidence, "userMessage", userMessage);
        evidence.put("identifiers", new ArrayList<>(identifiers.values()));
        evidence.put("missing", missing);
        evidence.put("toolCalls", toolCalls);
        return java.util.Optional.of(new Finding("MISSING_ENTITY_ARG", "WARN",
                Utils.truncate(summary, 240), evidence));
    }

    private static Map<String, String> extractIdentifiers(String message) {
        Map<String, String> ids = new LinkedHashMap<>();
        Matcher hash = HASH_ID.matcher(message);
        while (hash.find()) {
            collectId(ids, hash.group());
        }
        Matcher prefix = PREFIX_ID.matcher(message);
        while (prefix.find()) {
            collectId(ids, prefix.group(1));
        }
        Matcher number = LONG_NUMBER.matcher(message);
        while (number.find()) {
            collectId(ids, number.group());
        }
        return ids;
    }

    private static void collectId(Map<String, String> ids, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        String stripped = value.startsWith("#") ? value.substring(1) : value;
        if (stripped.length() < 3) {
            return;
        }
        ids.putIfAbsent(stripped.toLowerCase(Locale.ROOT), value);
    }

    private static java.util.Optional<Finding> costDrift(Integer promptTokens, List<Integer> baseline) {
        if (promptTokens == null || baseline == null) {
            return java.util.Optional.empty();
        }
        List<Integer> samples = baseline.stream().filter(Objects::nonNull).sorted().toList();
        if (samples.size() < 20) {
            return java.util.Optional.empty();
        }
        int p95 = percentile(samples, 0.95);
        int p50 = percentile(samples, 0.50);
        if (promptTokens <= p95 * 2L || promptTokens - p95 <= 2000) {
            return java.util.Optional.empty();
        }
        String summary = "Prompt Token 明显高于同 Agent 近 7 天基线（实际 " + promptTokens + "，P95 " + p95 + "）";
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("promptTokens", promptTokens);
        evidence.put("baselineP50", p50);
        evidence.put("baselineP95", p95);
        evidence.put("baselineSamples", samples.size());
        return java.util.Optional.of(new Finding("COST_DRIFT", "INFO",
                Utils.truncate(summary, 240), evidence));
    }

    private static int percentile(List<Integer> sorted, double ratio) {
        int index = (int) Math.ceil(sorted.size() * ratio) - 1;
        index = Math.max(0, Math.min(sorted.size() - 1, index));
        return sorted.get(index);
    }

    private static void putEvidence(Map<String, Object> evidence, String key, String value) {
        if (value != null && !value.isBlank()) {
            evidence.put(key, Utils.truncate(value, EVIDENCE_FIELD_CHARS));
        }
    }

    private static JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return Utils.jsonMapper().readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return "";
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return "";
        }
        if (value.isObject() || value.isArray()) {
            return value.toString();
        }
        return value.asText("");
    }

    private static boolean bool(JsonNode node, String field) {
        if (node == null) {
            return false;
        }
        JsonNode value = node.get(field);
        return value != null && !value.isNull() && value.asBoolean(false);
    }
}
