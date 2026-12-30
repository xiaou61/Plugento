package io.github.xiaou61.plugento.channel.im;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.workflow.ApprovalCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class GroupChatParsingTest {

    @Test
    @DisplayName("钉钉群聊 @ 触发：isInAtList、@机器人名、配置前缀；无关消息忽略")
    void parsesDingTalkGroupTrigger() throws Exception {
        JsonNode at = Utils.jsonMapper().readTree("{\"isInAtList\":true}");
        JsonNode notAt = Utils.jsonMapper().readTree("{\"isInAtList\":false}");
        assertThat(ImChannelService.isDingTalkGroupAddressed(at, "任何文本", "助手", "!ai")).isTrue();
        assertThat(ImChannelService.isDingTalkGroupAddressed(notAt, "@助手 统计", "助手", "!ai")).isTrue();
        assertThat(ImChannelService.isDingTalkGroupAddressed(notAt, "!ai 统计", "助手", "!ai")).isTrue();
        assertThat(ImChannelService.isDingTalkGroupAddressed(notAt, "大家好", "助手", "!ai")).isFalse();
        assertThat(ImChannelService.stripGroupTrigger("@助手 统计 hello", "助手", "!ai")).isEqualTo("统计 hello");
        assertThat(ImChannelService.stripGroupTrigger("!ai 统计 hello", "助手", "!ai")).isEqualTo("统计 hello");
    }

    @Test
    @DisplayName("飞书群聊 @ 触发：mentions 机器人名、未配置机器人名视为 @机器人、配置前缀；其余忽略")
    void parsesFeishuGroupTrigger() throws Exception {
        JsonNode mentions = Utils.jsonMapper().readTree("[{\"key\":\"@_user_1\",\"name\":\"飞书助手\"}]");
        JsonNode otherMention = Utils.jsonMapper().readTree("[{\"key\":\"@_user_1\",\"name\":\"其他人\"}]");
        JsonNode none = Utils.jsonMapper().readTree("[]");
        assertThat(ImChannelService.isFeishuGroupAddressed(mentions, "@_user_1 你好", "你好", "飞书助手", ""))
                .isTrue();
        assertThat(ImChannelService.isFeishuGroupAddressed(otherMention, "@_user_1 你好", "你好", "", ""))
                .isTrue();
        assertThat(ImChannelService.isFeishuGroupAddressed(none, "无提及", "无提及", "", "")).isFalse();
        assertThat(ImChannelService.isFeishuGroupAddressed(none, "静默消息", "静默消息", "飞书助手", "/ai"))
                .isFalse();
        assertThat(ImChannelService.isFeishuGroupAddressed(none, "/ai 查询", "/ai 查询", "飞书助手", "/ai"))
                .isTrue();
        assertThat(ImChannelService.stripGroupTrigger("@_user_1 统计 hello", "飞书助手", "/ai")).isEqualTo("统计 hello");
        assertThat(ImChannelService.stripGroupTrigger("/ai 统计 hello", "飞书助手", "/ai")).isEqualTo("统计 hello");
    }

    @Test
    @DisplayName("IM 审批指令解析：同意/拒绝/转交与意见；无运行编号或非指令返回 null")
    void parsesApprovalCommands() {
        ApprovalCommand approve = ApprovalCommand.parse("同意 42 报销合理");
        assertThat(approve.action()).isEqualTo(ApprovalCommand.Action.APPROVE);
        assertThat(approve.runId()).isEqualTo(42L);
        assertThat(approve.comment()).isEqualTo("报销合理");
        assertThat(approve.toUserId()).isNull();

        ApprovalCommand reject = ApprovalCommand.parse("拒绝 #7");
        assertThat(reject.action()).isEqualTo(ApprovalCommand.Action.REJECT);
        assertThat(reject.runId()).isEqualTo(7L);
        assertThat(reject.comment()).isNull();

        ApprovalCommand transfer = ApprovalCommand.parse("转交 9 15 请张三处理");
        assertThat(transfer.action()).isEqualTo(ApprovalCommand.Action.TRANSFER);
        assertThat(transfer.runId()).isEqualTo(9L);
        assertThat(transfer.toUserId()).isEqualTo(15L);
        assertThat(transfer.comment()).isEqualTo("请张三处理");

        assertThat(ApprovalCommand.parse("同意")).isNull();
        assertThat(ApprovalCommand.parse("新会话")).isNull();
        assertThat(ApprovalCommand.parse("转交 9")).isNull();
        assertThat(ApprovalCommand.parse("同意 abc")).isNull();
        assertThat(ApprovalCommand.notifyText("报销流程", 5, "部门审批"))
                .contains("待审批").contains("报销流程").contains("#5").contains("部门审批")
                .contains("同意 5").contains("拒绝 5").contains("转交 5");
    }
}
