package io.github.xiaou61.plugento.a2a.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class A2aStatusMappingTest {

    @Test
    @DisplayName("Run 状态映射为 A2A TaskState（含 WAITING_CONFIRMATION → INPUT_REQUIRED）")
    void mapsRunStatus() {
        assertThat(A2aService.mapRunStatus("QUEUED")).isEqualTo("TASK_STATE_SUBMITTED");
        assertThat(A2aService.mapRunStatus("RUNNING")).isEqualTo("TASK_STATE_WORKING");
        assertThat(A2aService.mapRunStatus("WAITING_CONFIRMATION")).isEqualTo("TASK_STATE_INPUT_REQUIRED");
        assertThat(A2aService.mapRunStatus("COMPLETED")).isEqualTo("TASK_STATE_COMPLETED");
        assertThat(A2aService.mapRunStatus("FAILED")).isEqualTo("TASK_STATE_FAILED");
        assertThat(A2aService.mapRunStatus("CANCELLED")).isEqualTo("TASK_STATE_CANCELED");
        assertThat(A2aService.isTerminal("TASK_STATE_CANCELED")).isTrue();
        assertThat(A2aService.isTerminal("TASK_STATE_WORKING")).isFalse();
        assertThat(A2aService.isInterrupted("TASK_STATE_INPUT_REQUIRED")).isTrue();
    }

    @Test
    @DisplayName("工作流运行状态映射为 A2A TaskState（WAITING_APPROVAL → INPUT_REQUIRED）")
    void mapsWorkflowStatus() {
        assertThat(A2aService.mapWorkflowStatus("PENDING")).isEqualTo("TASK_STATE_SUBMITTED");
        assertThat(A2aService.mapWorkflowStatus("RUNNING")).isEqualTo("TASK_STATE_WORKING");
        assertThat(A2aService.mapWorkflowStatus("WAITING_APPROVAL")).isEqualTo("TASK_STATE_INPUT_REQUIRED");
        assertThat(A2aService.mapWorkflowStatus("COMPLETED")).isEqualTo("TASK_STATE_COMPLETED");
        assertThat(A2aService.mapWorkflowStatus("FAILED")).isEqualTo("TASK_STATE_FAILED");
        assertThat(A2aService.mapWorkflowStatus("CANCELLED")).isEqualTo("TASK_STATE_CANCELED");
    }
}
