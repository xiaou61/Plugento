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

    @Test
    @DisplayName("步骤 JSON 解析：并行步骤保留子步骤与失败策略，子流程步骤保留目标与输入模板（ADR-0084）")
    void parsesParallelAndSubflowSteps() {
        var steps = WorkflowService.parseSteps("""
                [{"name":"并行","type":"parallel","onError":"continue","timeoutSeconds":60,
                  "subSteps":[{"name":"甲","agentProfileId":11,"prompt":"处理：{{input}}"},
                              {"name":"乙","agentProfileId":22,"prompt":"复核：{{previous}}"}]},
                 {"name":"子流程","type":"subflow","subWorkflowId":9,"inputTemplate":"输入：{{previous}}"}]
                """);
        assertThat(steps).hasSize(2);
        var parallel = steps.get(0);
        assertThat(parallel.type()).isEqualTo("parallel");
        assertThat(parallel.onError()).isEqualTo("continue");
        assertThat(parallel.timeoutSeconds()).isEqualTo(60);
        assertThat(parallel.subSteps()).hasSize(2);
        assertThat(parallel.subSteps().get(0).name()).isEqualTo("甲");
        assertThat(parallel.subSteps().get(0).agentProfileId()).isEqualTo(11L);
        assertThat(parallel.subSteps().get(1).prompt()).isEqualTo("复核：{{previous}}");
        var subflow = steps.get(1);
        assertThat(subflow.type()).isEqualTo("subflow");
        assertThat(subflow.subWorkflowId()).isEqualTo(9L);
        assertThat(subflow.inputTemplate()).isEqualTo("输入：{{previous}}");
    }

    @Test
    @DisplayName("并行聚合输出：[子步骤名] 输出；continue 策略标注失败项")
    void aggregatesParallelOutput() {
        ParallelState.SubStep ok1 = new ParallelState.SubStep();
        ok1.name = "甲";
        ok1.status = "COMPLETED";
        ok1.output = "结果A";
        ParallelState.SubStep ok2 = new ParallelState.SubStep();
        ok2.name = "乙";
        ok2.status = "COMPLETED";
        ok2.output = "结果B";
        ParallelState.SubStep failed = new ParallelState.SubStep();
        failed.name = "丙";
        failed.status = "FAILED";
        failed.errorMessage = "模型超时";
        String success = WorkflowService.aggregateParallelOutput(java.util.List.of(ok1, ok2), false);
        assertThat(success).isEqualTo("[甲] 结果A\n\n[乙] 结果B");
        String withFailure = WorkflowService.aggregateParallelOutput(java.util.List.of(ok1, failed), true);
        assertThat(withFailure).isEqualTo("[甲] 结果A\n\n[丙] 失败：模型超时");
    }
}
