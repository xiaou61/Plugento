package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi.AgentVersionDiffItem;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Agent 配置版本快照序列化、还原与字段级 diff（ADR-0096，纯函数式工具）。 */
final class AgentVersionSnapshots {

    private static final List<String> FIELDS = List.of(
            "name", "icon", "avatarStyleJson", "description", "category", "runtimeKind", "systemPrompt",
            "promptTemplateId", "promptVersionNo", "promptVariablesJson", "modelProfileId", "skillKeysJson",
            "pluginKeysJson", "knowledgeBaseKeysJson", "isDefault", "enabled");

    private AgentVersionSnapshots() {}

    static String serialize(AgentProfileRow row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", row.name);
        map.put("icon", row.icon);
        map.put("avatarStyleJson", row.avatarStyleJson);
        map.put("description", row.description);
        map.put("category", row.category);
        map.put("runtimeKind", row.runtimeKind);
        map.put("systemPrompt", row.systemPrompt);
        map.put("promptTemplateId", row.promptTemplateId);
        map.put("promptVersionNo", row.promptVersionNo);
        map.put("promptVariablesJson", row.promptVariablesJson);
        map.put("modelProfileId", row.modelProfileId);
        map.put("skillKeysJson", row.skillKeysJson);
        map.put("pluginKeysJson", row.pluginKeysJson);
        map.put("knowledgeBaseKeysJson", row.knowledgeBaseKeysJson);
        map.put("isDefault", row.isDefault);
        map.put("enabled", row.enabled);
        return Utils.stringifyOrFallback(map, "{}");
    }

    /** 把快照字段覆盖到 AgentProfileRow（用于回滚与灰度可选配置）；无法解析时返回 false。 */
    static boolean apply(AgentProfileRow row, String snapshotJson) {
        if (snapshotJson == null || snapshotJson.isBlank()) {
            return false;
        }
        try {
            JsonNode root = Utils.jsonMapper().readTree(snapshotJson);
            if (root == null || !root.isObject()) {
                return false;
            }
            if (root.hasNonNull("name")) {
                row.name = root.get("name").asText();
            }
            if (root.hasNonNull("icon")) {
                row.icon = root.get("icon").asText();
            }
            row.avatarStyleJson = textOrNull(root, "avatarStyleJson");
            row.description = textOrNull(root, "description");
            if (root.hasNonNull("category")) {
                row.category = root.get("category").asText();
            }
            if (root.hasNonNull("runtimeKind")) {
                row.runtimeKind = root.get("runtimeKind").asText();
            }
            if (root.hasNonNull("systemPrompt")) {
                row.systemPrompt = root.get("systemPrompt").asText();
            }
            row.promptTemplateId = longOrNull(root, "promptTemplateId");
            row.promptVersionNo = intOrNull(root, "promptVersionNo");
            row.promptVariablesJson = textOrNull(root, "promptVariablesJson");
            row.modelProfileId = longOrNull(root, "modelProfileId");
            row.skillKeysJson = textOrNull(root, "skillKeysJson");
            row.pluginKeysJson = textOrNull(root, "pluginKeysJson");
            row.knowledgeBaseKeysJson = textOrNull(root, "knowledgeBaseKeysJson");
            if (root.hasNonNull("isDefault")) {
                row.isDefault = root.get("isDefault").asBoolean(false);
            }
            if (root.hasNonNull("enabled")) {
                row.enabled = root.get("enabled").asBoolean(true);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static List<AgentVersionDiffItem> diff(String fromJson, String toJson) {
        List<AgentVersionDiffItem> items = new ArrayList<>();
        JsonNode from = parse(fromJson);
        JsonNode to = parse(toJson);
        for (String field : FIELDS) {
            String left = fieldText(from, field);
            String right = fieldText(to, field);
            if (!java.util.Objects.equals(left, right)) {
                items.add(new AgentVersionDiffItem(field, Utils.truncate(left == null ? "" : left, 500),
                        Utils.truncate(right == null ? "" : right, 500)));
            }
        }
        return items;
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

    private static String fieldText(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        return value.isValueNode() ? value.asText() : value.toString();
    }

    private static String textOrNull(JsonNode root, String field) {
        JsonNode value = root.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static Long longOrNull(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            return value.asLong();
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : Utils.parseLongOrNull(text);
    }

    private static Integer intOrNull(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            return value.asInt();
        }
        String text = value.asText();
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
