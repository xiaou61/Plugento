package io.github.xiaou61.plugento.channel.wecom;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeComGroupTriggerTest {

    @Test
    @DisplayName("企业微信群聊 @ 触发与文本清理：@机器人名、@ 开头、配置前缀")
    void parsesWeComGroupTrigger() {
        assertThat(WeComChannelService.isGroupAddressed("@助手 统计", "助手", "")).isTrue();
        assertThat(WeComChannelService.isGroupAddressed("@其他人 统计", "助手", "")).isTrue();
        assertThat(WeComChannelService.isGroupAddressed("!ai 统计", "助手", "!ai")).isTrue();
        assertThat(WeComChannelService.isGroupAddressed("普通聊天", "助手", "!ai")).isFalse();
        assertThat(WeComChannelService.stripGroupTrigger("@助手 统计 hello", "助手", "")).isEqualTo("统计 hello");
        assertThat(WeComChannelService.stripGroupTrigger("!ai 统计 hello", "助手", "!ai")).isEqualTo("统计 hello");
    }
}
