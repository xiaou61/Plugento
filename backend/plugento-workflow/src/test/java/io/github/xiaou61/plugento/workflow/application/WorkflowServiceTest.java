package io.github.xiaou61.plugento.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WorkflowServiceTest {

    @Test
    @DisplayName("提示词模板：{{input}} 与 {{previous}} 替换，空白模板回退运行输入")
    void rendersPromptTemplates() {
        assertThat(WorkflowService.renderPrompt("处理：{{input}}", "原始输入", "上一步结果")).isEqualTo("处理：原始输入");
        assertThat(WorkflowService.renderPrompt("基于上一步：{{previous}}", "原始输入", "上一步结果"))
                .isEqualTo("基于上一步：上一步结果");
        assertThat(WorkflowService.renderPrompt("汇总 {{input}} + {{previous}}", "A", "B")).isEqualTo("汇总 A + B");
        assertThat(WorkflowService.renderPrompt("", "原始输入", "上一步结果")).isEqualTo("原始输入");
        assertThat(WorkflowService.renderPrompt("   ", "原始输入", null)).isEqualTo("原始输入");
        assertThat(WorkflowService.renderPrompt("固定提示", "原始输入", "上一步结果")).isEqualTo("固定提示");
    }

    @Test
    @DisplayName("步骤 JSON 解析：保留顺序、类型、agentProfileId 与提示词")
    void parsesStepsJson() {
        var steps = WorkflowService.parseSteps("""
                [{"name":"第一步","type":"agent","agentProfileId":12,"prompt":"处理：{{input}}"},
                 {"name":"审批","type":"approval","agentProfileId":null,"prompt":""},
                 {"name":"第二步","type":"agent","agentProfileId":34,"prompt":"基于上一步：{{previous}}"}]
                """);
        assertThat(steps).hasSize(3);
        assertThat(steps.get(0).index()).isZero();
        assertThat(steps.get(0).name()).isEqualTo("第一步");
        assertThat(steps.get(0).type()).isEqualTo("agent");
        assertThat(steps.get(0).agentProfileId()).isEqualTo(12L);
        assertThat(steps.get(1).type()).isEqualTo("approval");
        assertThat(steps.get(1).agentProfileId()).isNull();
        assertThat(steps.get(2).index()).isEqualTo(2);
        assertThat(steps.get(2).prompt()).isEqualTo("基于上一步：{{previous}}");
        assertThat(WorkflowService.parseSteps("[]")).isEmpty();
        assertThat(WorkflowService.parseSteps("")).isEmpty();
    }
    @Test
    @DisplayName("条件表达式：解析 {{input}}/{{previous}} 与五种比较操作符，支持带引号文本")
    void evaluatesConditionExpressions() {
        assertThat(WorkflowService.evaluateCondition("{{previous}} contains 通过", "in", "审批通过")).isTrue();
        assertThat(WorkflowService.evaluateCondition("{{previous}} notContains 拒绝", "in", "审批通过")).isTrue();
        assertThat(WorkflowService.evaluateCondition("{{input}} equals \"P0\"", "P0", "")).isTrue();
        assertThat(WorkflowService.evaluateCondition("{{input}} startsWith 请", "请帮我汇总", "")).isTrue();
        assertThat(WorkflowService.evaluateCondition("{{previous}} endsWith 完成", "in", "处理完成")).isTrue();
        assertThat(WorkflowService.evaluateCondition("{{previous}} contains 通过", "in", "")).isFalse();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> WorkflowService.evaluateCondition("bad expression", "", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("步骤 JSON 解析：审批通知与超时升级配置（ADR-0086）")
    void parsesApprovalNotificationAndEscalationFields() {
        var steps = WorkflowService.parseSteps("""
                [{"name":"审批","type":"approval","approvalMode":"ANY","approverUserIds":[2],
                  "timeoutMinutes":30,"notifyOnCreate":false,"notifyChannel":"email",
                  "escalateUserIds":[3,4],"escalateBeforeMinutes":10}]
                """);
        assertThat(steps).hasSize(1);
        var step = steps.get(0);
        assertThat(step.notifyOnCreate()).isFalse();
        assertThat(step.notifyChannel()).isEqualTo("email");
        assertThat(step.escalateUserIds()).containsExactly(3L, 4L);
        assertThat(step.escalateBeforeMinutes()).isEqualTo(10);
    }

    @Test
    @DisplayName("步骤 JSON 解析：条件步骤保留 condition/trueStep/falseStep")
    void parsesConditionStepFields() {
        var steps = WorkflowService.parseSteps("""
                [{"name":"判断","type":"condition","condition":"{{previous}} contains 需要","trueStep":2,"falseStep":3}]
                """);
        assertThat(steps).hasSize(1);
        assertThat(steps.get(0).type()).isEqualTo("condition");
        assertThat(steps.get(0).condition()).isEqualTo("{{previous}} contains 需要");
        assertThat(steps.get(0).trueStep()).isEqualTo(2);
        assertThat(steps.get(0).falseStep()).isEqualTo(3);
    }
}
