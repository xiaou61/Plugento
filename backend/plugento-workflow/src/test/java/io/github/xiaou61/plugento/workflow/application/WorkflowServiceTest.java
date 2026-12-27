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
}
