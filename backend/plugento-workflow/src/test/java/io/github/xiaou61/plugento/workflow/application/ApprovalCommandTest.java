package io.github.xiaou61.plugento.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.workflow.ApprovalCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ApprovalCommandTest {

    @Test
    @DisplayName("渠道审批指令解析：同意/拒绝/转交带运行编号与可选意见")
    void parsesCommands() {
        ApprovalCommand approve = ApprovalCommand.parse("通过 12 同意报销");
        assertThat(approve.action()).isEqualTo(ApprovalCommand.Action.APPROVE);
        assertThat(approve.runId()).isEqualTo(12L);
        assertThat(approve.comment()).isEqualTo("同意报销");
        ApprovalCommand reject = ApprovalCommand.parse("拒绝 3 预算不足");
        assertThat(reject.action()).isEqualTo(ApprovalCommand.Action.REJECT);
        assertThat(reject.runId()).isEqualTo(3L);
        assertThat(reject.comment()).isEqualTo("预算不足");
        ApprovalCommand transfer = ApprovalCommand.parse("转交 5 9 交给财务");
        assertThat(transfer.action()).isEqualTo(ApprovalCommand.Action.TRANSFER);
        assertThat(transfer.toUserId()).isEqualTo(9L);
        assertThat(transfer.comment()).isEqualTo("交给财务");
        assertThat(ApprovalCommand.parse("同意")).isNull();
        assertThat(ApprovalCommand.parse("随便说点什么")).isNull();
    }
}
