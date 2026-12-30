package io.github.xiaou61.plugento.kernel.api.channel;

import java.util.List;

/**
 * 统一消息卡片模型（ADR-0086）：渠道按各自能力渲染为飞书 interactive card / 企微 template_card / 钉钉 actionCard，
 * 不支持交互卡片时退化为 {@link #toPlainText()}（文本 + 回复指令）。payload 由渠道渲染器透传到回调，用于定位确认单等业务对象。
 */
public record ChannelCard(String title, String markdown, List<Button> buttons, String fallbackHint) {

    public enum Action {
        CONFIRM, CANCEL, REJECT, APPROVE, CUSTOM
    }

    public record Button(String label, Action action, String payload) {}

    public ChannelCard {
        title = title == null ? "" : title;
        markdown = markdown == null ? "" : markdown;
        buttons = buttons == null ? List.of() : List.copyOf(buttons);
        fallbackHint = fallbackHint == null ? "" : fallbackHint;
    }

    /** 渠道不支持交互卡片时的纯文本降级：标题 + 正文 + 提示（如回复指令）。 */
    public String toPlainText() {
        StringBuilder out = new StringBuilder();
        if (!title.isBlank()) {
            out.append("【").append(title).append("】\n");
        }
        if (!markdown.isBlank()) {
            out.append(markdown);
            if (!markdown.endsWith("\n")) {
                out.append('\n');
            }
        }
        if (!fallbackHint.isBlank()) {
            out.append(fallbackHint);
        }
        return out.toString().trim();
    }

    public static ChannelCard confirmation(String taskId, String toolName, String argumentsPreview) {
        String preview = argumentsPreview == null ? "" : argumentsPreview;
        String body = "需要确认执行工具「" + toolName + "」\n参数预览：" + preview;
        return new ChannelCard("需要确认工具执行", body,
                List.of(new Button("同意执行", Action.CONFIRM, taskId),
                        new Button("拒绝", Action.REJECT, taskId)),
                "请回复「同意」或「拒绝」（确认单号 " + taskId + "）。");
    }
}
