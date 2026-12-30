package io.github.xiaou61.plugento.channel.im;

import io.github.xiaou61.plugento.kernel.api.channel.ChannelCard;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 钉钉卡片渲染（ADR-0086）：有可访问的动作链接时渲染 actionCard（markdown + 按钮链接），
 * 否则退化为纯文本 + 回复指令（钉钉群机器人回调不提供按钮回调能力）。
 */
final class DingTalkCardRenderer {

    private DingTalkCardRenderer() {}

    static String renderMarkdown(ChannelCard card) {
        StringBuilder out = new StringBuilder();
        if (!card.title().isBlank()) {
            out.append("### ").append(card.title()).append('\n');
        }
        out.append(card.markdown());
        if (!card.fallbackHint().isBlank()) {
            out.append("\n\n").append(card.fallbackHint());
        }
        return out.toString();
    }

    /** actionUrlBase 为空或没有按钮时返回 null（调用方发送文本降级）。 */
    static Map<String, Object> renderActionCard(ChannelCard card, String actionUrlBase) {
        if (actionUrlBase == null || actionUrlBase.isBlank() || card.buttons().isEmpty()) {
            return null;
        }
        List<Map<String, Object>> btns = new ArrayList<>();
        for (ChannelCard.Button button : card.buttons()) {
            Map<String, Object> btn = new LinkedHashMap<>();
            btn.put("title", button.label());
            String separator = actionUrlBase.contains("?") ? "&" : "?";
            btn.put("actionURL", actionUrlBase + separator + "action="
                    + button.action().name().toLowerCase(Locale.ROOT) + "&payload="
                    + URLEncoder.encode(button.payload() == null ? "" : button.payload(), StandardCharsets.UTF_8));
            btns.add(btn);
        }
        Map<String, Object> actionCard = new LinkedHashMap<>();
        actionCard.put("title", card.title());
        actionCard.put("text", renderMarkdown(card));
        actionCard.put("btnOrientation", "1");
        actionCard.put("btns", btns);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("msgtype", "actionCard");
        body.put("actionCard", actionCard);
        return body;
    }
}
