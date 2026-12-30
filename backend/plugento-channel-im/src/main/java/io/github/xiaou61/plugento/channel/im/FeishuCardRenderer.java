package io.github.xiaou61.plugento.channel.im;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.channel.ChannelCard;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** 飞书交互卡片（interactive card）渲染与回调 value 解析（ADR-0086）。 */
final class FeishuCardRenderer {

    record CardAction(ChannelCard.Action action, String payload) {}

    private FeishuCardRenderer() {}

    static Map<String, Object> renderInteractive(ChannelCard card) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("config", Map.of("wide_screen_mode", true));
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("title", Map.of("tag", "plain_text", "content", card.title()));
        header.put("template", "blue");
        out.put("header", header);
        List<Object> elements = new ArrayList<>();
        elements.add(Map.of("tag", "markdown", "content", card.markdown()));
        if (!card.buttons().isEmpty()) {
            List<Map<String, Object>> actions = new ArrayList<>();
            for (ChannelCard.Button button : card.buttons()) {
                Map<String, Object> action = new LinkedHashMap<>();
                action.put("tag", "button");
                action.put("text", Map.of("tag", "plain_text", "content", button.label()));
                action.put("type", button.action() == ChannelCard.Action.CONFIRM
                        || button.action() == ChannelCard.Action.APPROVE ? "primary"
                        : button.action() == ChannelCard.Action.REJECT
                                || button.action() == ChannelCard.Action.CANCEL ? "danger" : "default");
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("action", button.action().name());
                value.put("payload", button.payload() == null ? "" : button.payload());
                action.put("value", value);
                actions.add(action);
            }
            elements.add(Map.of("tag", "action", "actions", actions));
        }
        out.put("elements", elements);
        return out;
    }

    /** 解析卡片按钮回调 value（对象或 JSON 字符串）。 */
    static CardAction parseAction(Object value) {
        JsonNode node = null;
        if (value instanceof JsonNode jsonNode) {
            node = jsonNode;
        } else if (value instanceof String text && !text.isBlank()) {
            try {
                node = Utils.jsonMapper().readTree(text);
            } catch (Exception e) {
                return null;
            }
        }
        if (node == null || !node.isObject()) {
            return null;
        }
        String actionText = node.path("action").asText("").trim().toUpperCase(Locale.ROOT);
        ChannelCard.Action action;
        try {
            action = ChannelCard.Action.valueOf(actionText);
        } catch (IllegalArgumentException e) {
            action = switch (actionText) {
                case "YES", "OK" -> ChannelCard.Action.CONFIRM;
                case "NO" -> ChannelCard.Action.REJECT;
                default -> null;
            };
        }
        if (action == null) {
            return null;
        }
        return new CardAction(action, node.path("payload").asText(""));
    }

    static boolean isApprove(ChannelCard.Action action) {
        return action == ChannelCard.Action.CONFIRM || action == ChannelCard.Action.APPROVE;
    }
}
