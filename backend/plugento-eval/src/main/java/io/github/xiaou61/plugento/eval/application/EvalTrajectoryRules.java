package io.github.xiaou61.plugento.eval.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.eval.EvalApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * 评测中心 3.0 轨迹指标（ADR-0106）：从 session_events 的 TOOL_CALL / TOOL_RESULT 计算
 * 步骤数、冗余调用、无效工具错误率、首次成功步数与工具选择准确率（期望工具集合 vs 实际，Jaccard）。
 * 纯函数、容错解析 payload。
 */
public final class EvalTrajectoryRules {

    private static final int MAX_SEQUENCE = 50;

    private EvalTrajectoryRules() {}

    public record Event(String type, String payloadJson) {}

    public record Trajectory(int steps, int redundantCalls, int invalidToolErrors, Double invalidToolRate,
            Integer firstSuccessStep, List<String> expectedTools, List<String> actualTools,
            Double toolSelectionAccuracy, boolean trajectoryPassed, List<String> matched, List<String> missing,
            List<String> unexpected, List<String> sequence) {
        public Trajectory {
            expectedTools = expectedTools == null ? List.of() : List.copyOf(expectedTools);
            actualTools = actualTools == null ? List.of() : List.copyOf(actualTools);
            matched = matched == null ? List.of() : List.copyOf(matched);
            missing = missing == null ? List.of() : List.copyOf(missing);
            unexpected = unexpected == null ? List.of() : List.copyOf(unexpected);
            sequence = sequence == null ? List.of() : List.copyOf(sequence);
        }

        public static Trajectory empty() {
            return new Trajectory(0, 0, 0, 0.0, null, List.of(), List.of(), null, true, List.of(), List.of(),
                    List.of(), List.of());
        }

        public EvalApi.TrajectoryView toView() {
            return new EvalApi.TrajectoryView(steps, redundantCalls, invalidToolErrors, invalidToolRate,
                    firstSuccessStep, expectedTools, actualTools, toolSelectionAccuracy, trajectoryPassed);
        }
    }

    private static final class Call {
        private final String toolName;
        private final String arguments;
        private final String callId;
        private Boolean error;

        private Call(String toolName, String arguments, String callId) {
            this.toolName = toolName;
            this.arguments = arguments;
            this.callId = callId;
        }
    }

    public static Trajectory evaluate(List<Event> events, List<String> expectedTools) {
        List<String> expected = normalizeNames(expectedTools);
        List<Call> calls = new ArrayList<>();
        Map<String, Call> byCallId = new LinkedHashMap<>();
        List<Call> pending = new ArrayList<>();
        if (events != null) {
            for (Event event : events) {
                if (event == null || event.type() == null) {
                    continue;
                }
                if ("TOOL_CALL".equals(event.type())) {
                    JsonNode payload = parse(event.payloadJson());
                    String callId = text(payload, "toolCallId");
                    String toolName = text(payload, "toolName");
                    if (toolName.isBlank()) {
                        toolName = "未知工具";
                    }
                    Call call = new Call(toolName, text(payload, "argumentsJson"), callId);
                    calls.add(call);
                    if (!callId.isBlank()) {
                        byCallId.put(callId, call);
                    } else {
                        pending.add(call);
                    }
                } else if ("TOOL_RESULT".equals(event.type())) {
                    JsonNode payload = parse(event.payloadJson());
                    boolean error = bool(payload, "error");
                    String callId = text(payload, "toolCallId");
                    Call target = !callId.isBlank() ? byCallId.get(callId) : null;
                    if (target == null && !pending.isEmpty()) {
                        target = pending.remove(0);
                    }
                    if (target != null && target.error == null) {
                        target.error = error;
                    }
                }
            }
        }
        int steps = calls.size();
        int redundant = 0;
        int errors = 0;
        Integer firstSuccessStep = null;
        LinkedHashSet<String> actual = new LinkedHashSet<>();
        LinkedHashSet<String> seenCalls = new LinkedHashSet<>();
        List<String> sequence = new ArrayList<>();
        for (int i = 0; i < calls.size(); i++) {
            Call call = calls.get(i);
            actual.add(call.toolName);
            if (sequence.size() < MAX_SEQUENCE) {
                sequence.add(call.toolName);
            }
            String signature = call.toolName + "|" + (call.arguments == null ? "" : call.arguments.trim());
            if (!seenCalls.add(signature)) {
                redundant++;
            }
            boolean failed = call.error == null || call.error;
            if (failed) {
                errors++;
            } else if (firstSuccessStep == null) {
                firstSuccessStep = i + 1;
            }
        }
        Double invalidToolRate = steps == 0 ? 0.0 : round4((double) errors / steps);
        List<String> actualTools = List.copyOf(actual);
        if (expected.isEmpty()) {
            return new Trajectory(steps, redundant, errors, invalidToolRate, firstSuccessStep, List.of(),
                    actualTools, null, true, List.of(), List.of(), List.of(), sequence);
        }
        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String name : expected) {
            if (actual.contains(name)) {
                matched.add(name);
            } else {
                missing.add(name);
            }
        }
        List<String> unexpected = new ArrayList<>();
        for (String name : actualTools) {
            if (!expected.contains(name)) {
                unexpected.add(name);
            }
        }
        LinkedHashSet<String> union = new LinkedHashSet<>(expected);
        union.addAll(actualTools);
        double accuracy = union.isEmpty() ? 1.0 : round4((double) matched.size() / union.size());
        boolean passed = missing.isEmpty() && unexpected.isEmpty();
        return new Trajectory(steps, redundant, errors, invalidToolRate, firstSuccessStep, expected, actualTools,
                accuracy, passed, matched, missing, unexpected, sequence);
    }

    public static String toJson(Trajectory trajectory) {
        if (trajectory == null) {
            return null;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("steps", trajectory.steps());
        map.put("redundantCalls", trajectory.redundantCalls());
        map.put("invalidToolErrors", trajectory.invalidToolErrors());
        map.put("invalidToolRate", trajectory.invalidToolRate());
        map.put("firstSuccessStep", trajectory.firstSuccessStep());
        map.put("expectedTools", trajectory.expectedTools());
        map.put("actualTools", trajectory.actualTools());
        map.put("toolSelectionAccuracy", trajectory.toolSelectionAccuracy());
        map.put("trajectoryPassed", trajectory.trajectoryPassed());
        map.put("matched", trajectory.matched());
        map.put("missing", trajectory.missing());
        map.put("unexpected", trajectory.unexpected());
        map.put("sequence", trajectory.sequence());
        return Utils.stringifyOrFallback(map, "{}");
    }

    public static Trajectory fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            if (node == null || !node.isObject()) {
                return null;
            }
            return new Trajectory(
                    intValue(node, "steps", 0),
                    intValue(node, "redundantCalls", 0),
                    intValue(node, "invalidToolErrors", 0),
                    doubleValue(node, "invalidToolRate"),
                    node.hasNonNull("firstSuccessStep") ? node.get("firstSuccessStep").asInt() : null,
                    stringList(node, "expectedTools"),
                    stringList(node, "actualTools"),
                    doubleValue(node, "toolSelectionAccuracy"),
                    !node.has("trajectoryPassed") || node.get("trajectoryPassed").asBoolean(true),
                    stringList(node, "matched"),
                    stringList(node, "missing"),
                    stringList(node, "unexpected"),
                    stringList(node, "sequence"));
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> normalizeNames(List<String> raw) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (raw == null) {
            return List.of();
        }
        for (String item : raw) {
            if (item == null) {
                continue;
            }
            String name = item.trim();
            if (!name.isEmpty()) {
                out.add(name);
            }
        }
        return List.copyOf(out);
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
        if (node == null || !node.has(field)) {
            return "";
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText("");
    }

    private static boolean bool(JsonNode node, String field) {
        if (node == null || !node.has(field)) {
            return false;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return false;
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        String text = value.asText("").trim().toLowerCase(Locale.ROOT);
        return "true".equals(text) || "1".equals(text);
    }

    private static int intValue(JsonNode node, String field, int fallback) {
        return node.hasNonNull(field) && node.get(field).isNumber() ? node.get(field).asInt() : fallback;
    }

    private static Double doubleValue(JsonNode node, String field) {
        return node.hasNonNull(field) && node.get(field).isNumber() ? node.get(field).asDouble() : null;
    }

    private static List<String> stringList(JsonNode node, String field) {
        if (node == null || !node.has(field) || !node.get(field).isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : node.get(field)) {
            if (item != null && !item.isNull()) {
                out.add(item.asText(""));
            }
        }
        return List.copyOf(out);
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}
