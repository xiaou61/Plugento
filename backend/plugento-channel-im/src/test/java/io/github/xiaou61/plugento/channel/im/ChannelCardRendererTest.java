package io.github.xiaou61.plugento.channel.im;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.channel.ChannelCard;
import io.github.xiaou61.plugento.common.util.Utils;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChannelCardRendererTest {

    @Test
    @DisplayName("统一卡片模型：确认卡文本降级包含标题、工具与回复指令")
    void rendersPlainTextFallback() {
        ChannelCard card = ChannelCard.confirmation("cf_123", "word_count", "{\"text\":\"hello\"}");
        assertThat(card.toPlainText())
                .contains("需要确认工具执行")
                .contains("需要确认执行工具「word_count」")
                .contains("参数预览")
                .contains("请回复「同意」或「拒绝」")
                .contains("cf_123");
    }

    @Test
    @DisplayName("飞书交互卡片渲染：标题、Markdown 正文与按钮 value 动作")
    @SuppressWarnings("unchecked")
    void rendersFeishuInteractiveCard() {
        ChannelCard card = new ChannelCard("审批通知", "**待审批** 运行 #1",
                List.of(new ChannelCard.Button("同意", ChannelCard.Action.CONFIRM, "cf_1"),
                        new ChannelCard.Button("拒绝", ChannelCard.Action.REJECT, "cf_1")),
                "回复「同意」或「拒绝」");
        Map<String, Object> json = FeishuCardRenderer.renderInteractive(card);
        assertThat(json).containsKey("header");
        Map<String, Object> header = (Map<String, Object>) json.get("header");
        assertThat(((Map<String, Object>) header.get("title")).get("content")).isEqualTo("审批通知");
        List<Object> elements = (List<Object>) json.get("elements");
        assertThat(elements).hasSize(2);
        Map<String, Object> markdown = (Map<String, Object>) elements.get(0);
        assertThat(markdown.get("content")).isEqualTo("**待审批** 运行 #1");
        Map<String, Object> action = (Map<String, Object>) elements.get(1);
        List<Map<String, Object>> actions = (List<Map<String, Object>>) action.get("actions");
        assertThat(actions).hasSize(2);
        assertThat(actions.get(0).get("type")).isEqualTo("primary");
        assertThat(actions.get(1).get("type")).isEqualTo("danger");
        Map<String, Object> value = (Map<String, Object>) actions.get(0).get("value");
        assertThat(value).containsEntry("action", "CONFIRM").containsEntry("payload", "cf_1");
    }

    @Test
    @DisplayName("飞书卡片回调 value 解析：对象、JSON 字符串与非法值")
    void parsesFeishuCardAction() throws Exception {
        var fromObject = FeishuCardRenderer.parseAction(
                Utils.jsonMapper().readTree("{\"action\":\"CONFIRM\",\"payload\":\"cf_9\"}"));
        assertThat(fromObject).isNotNull();
        assertThat(fromObject.action()).isEqualTo(ChannelCard.Action.CONFIRM);
        assertThat(fromObject.payload()).isEqualTo("cf_9");
        var fromString = FeishuCardRenderer.parseAction("{\"action\":\"reject\",\"payload\":\"cf_9\"}");
        assertThat(fromString.action()).isEqualTo(ChannelCard.Action.REJECT);
        assertThat(FeishuCardRenderer.isApprove(fromObject.action())).isTrue();
        assertThat(FeishuCardRenderer.isApprove(fromString.action())).isFalse();
        assertThat(FeishuCardRenderer.parseAction("{\"action\":\"UNKNOWN\"}")).isNull();
        assertThat(FeishuCardRenderer.parseAction("not-json")).isNull();
    }

    @Test
    @DisplayName("钉钉 actionCard 渲染：有动作链接时生成 btns 与编码后的 actionURL，无链接返回 null 走文本降级")
    @SuppressWarnings("unchecked")
    void rendersDingTalkActionCard() {
        ChannelCard card = ChannelCard.confirmation("cf_2", "word_count", "{}");
        assertThat(DingTalkCardRenderer.renderActionCard(card, "")).isNull();
        assertThat(DingTalkCardRenderer.renderMarkdown(card)).contains("需要确认工具执行").contains("回复「同意」");
        Map<String, Object> body = DingTalkCardRenderer.renderActionCard(card, "https://example.test/confirm");
        assertThat(body).containsEntry("msgtype", "actionCard");
        Map<String, Object> actionCard = (Map<String, Object>) body.get("actionCard");
        List<Map<String, Object>> btns = (List<Map<String, Object>>) actionCard.get("btns");
        assertThat(btns).hasSize(2);
        assertThat(String.valueOf(btns.get(0).get("actionURL")))
                .startsWith("https://example.test/confirm?action=confirm&payload=cf_2");
        assertThat(String.valueOf(btns.get(1).get("actionURL"))).contains("action=reject");
    }
}
