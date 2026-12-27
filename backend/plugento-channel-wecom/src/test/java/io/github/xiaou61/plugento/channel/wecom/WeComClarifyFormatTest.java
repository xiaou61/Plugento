package io.github.xiaou61.plugento.channel.wecom;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeComClarifyFormatTest {

    @Test
    @DisplayName("ask_user_question 参数渲染为文本 + 扁平编号，并收集选项标签")
    void formatsQuestionsWithNumberedOptions() {
        List<String> labels = new ArrayList<>();
        String text = WeComChannelService.formatClarifyQuestions("""
                {"questions":[{"header":"对账月份","question":"请问要对账哪个月份？",
                  "options":[{"label":"上月","description":"上一个自然月"},{"label":"本月"}]}]}
                """, labels);
        assertThat(labels).containsExactly("上月", "本月");
        assertThat(text)
                .startsWith("【需要你的确认】")
                .contains("【对账月份】请问要对账哪个月份？")
                .contains("1. 上月（上一个自然月）")
                .contains("2. 本月")
                .contains("请直接回复选项编号或输入你的回答。");
    }

    @Test
    @DisplayName("多个问题按「第 N 问」拼接，自由文本问题无选项行")
    void formatsMultipleQuestions() {
        List<String> labels = new ArrayList<>();
        String text = WeComChannelService.formatClarifyQuestions(
                "{\"questions\":[{\"question\":\"要查哪个表？\",\"options\":[{\"label\":\"A表\"},{\"label\":\"B表\"}]},"
                        + "{\"question\":\"还有补充吗？\"}]}", labels);
        assertThat(labels).containsExactly("A表", "B表");
        assertThat(text)
                .contains("第 1 问：要查哪个表？")
                .contains("1. A表")
                .contains("2. B表")
                .contains("第 2 问：还有补充吗？");
    }

    @Test
    @DisplayName("非法/空洞参数返回空串，不抛异常")
    void invalidArgumentsReturnEmpty() {
        assertThat(WeComChannelService.formatClarifyQuestions("", new ArrayList<>())).isEmpty();
        assertThat(WeComChannelService.formatClarifyQuestions("not-json", new ArrayList<>())).isEmpty();
        assertThat(WeComChannelService.formatClarifyQuestions("{\"questions\":[]}", new ArrayList<>())).isEmpty();
        assertThat(WeComChannelService.formatClarifyQuestions("{\"questions\":[{\"question\":\"\"}]}",
                new ArrayList<>())).isEmpty();
    }

    @Test
    @DisplayName("编号回复映射为选项文字，单多选逗号/顿号/空格分隔；非法编号或自由文本原样返回")
    void mapsNumberedReplies() {
        List<String> labels = List.of("上月", "本月", "上季度");
        assertThat(WeComChannelService.mapClarifyReply("1", labels)).isEqualTo("上月");
        assertThat(WeComChannelService.mapClarifyReply("2", labels)).isEqualTo("本月");
        assertThat(WeComChannelService.mapClarifyReply("1,3", labels)).isEqualTo("上月、上季度");
        assertThat(WeComChannelService.mapClarifyReply("1、2", labels)).isEqualTo("上月、本月");
        assertThat(WeComChannelService.mapClarifyReply("1 2", labels)).isEqualTo("上月、本月");
        assertThat(WeComChannelService.mapClarifyReply("9", labels)).isEqualTo("9");
        assertThat(WeComChannelService.mapClarifyReply("上个月", labels)).isEqualTo("上个月");
        assertThat(WeComChannelService.mapClarifyReply("1 和 2", labels)).isEqualTo("1 和 2");
    }
}
