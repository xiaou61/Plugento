package io.github.xiaou61.plugento.workflow.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface WorkflowRunStepMapper {

    String COLUMNS = "id, run_id, step_index, step_name, step_type, agent_profile_id, prompt_text, condition_text, "
            + "true_step, false_step, status, session_id, child_run_id, output_text, error_message, approval_json, "
            + "timeout_seconds, max_retries, sub_steps_json, sub_workflow_id, input_template, remote_agent_id, "
            + "started_at, finished_at";

    @Insert("""
            INSERT INTO workflow_run_steps (run_id, step_index, step_name, step_type, agent_profile_id, prompt_text,
                                            condition_text, true_step, false_step, status, approval_json,
                                            timeout_seconds, max_retries, sub_steps_json, sub_workflow_id,
                                            input_template, remote_agent_id)
            VALUES (#{runId}, #{stepIndex}, #{stepName}, #{stepType}, #{agentProfileId}, #{promptText},
                    #{conditionText}, #{trueStep}, #{falseStep}, #{status}, #{approvalJson},
                    #{timeoutSeconds}, #{maxRetries}, #{subStepsJson}, #{subWorkflowId}, #{inputTemplate},
                    #{remoteAgentId})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(WorkflowRunStepRow row);

    @Update("""
            UPDATE workflow_run_steps SET status = #{status}, session_id = #{sessionId},
                   child_run_id = #{childRunId}, output_text = #{outputText}, error_message = #{errorMessage},
                   approval_json = #{approvalJson}, sub_steps_json = #{subStepsJson},
                   sub_workflow_id = #{subWorkflowId}, input_template = #{inputTemplate},
                   started_at = #{startedAt}, finished_at = #{finishedAt}
            WHERE id = #{id}
            """)
    int update(WorkflowRunStepRow row);

    @Update("""
            UPDATE workflow_run_steps SET status = #{row.status}, session_id = #{row.sessionId},
                   child_run_id = #{row.childRunId}, output_text = #{row.outputText},
                   error_message = #{row.errorMessage}, approval_json = #{row.approvalJson},
                   sub_steps_json = #{row.subStepsJson}, sub_workflow_id = #{row.subWorkflowId},
                   input_template = #{row.inputTemplate},
                   started_at = #{row.startedAt}, finished_at = #{row.finishedAt}
            WHERE id = #{row.id} AND status = #{expectedStatus}
            """)
    int updateIfStatus(@Param("row") WorkflowRunStepRow row, @Param("expectedStatus") String expectedStatus);

    /**
     * 审批状态条件更新：仅当步骤仍处于 expectedStatus 且 approval_json 未被并发修改时生效，
     * 用于会签逐人累计、转交与超时拒绝的乐观并发控制（返回 0 表示已被其他审批人修改）。
     */
    @Update("""
            UPDATE workflow_run_steps SET status = #{row.status}, approval_json = #{row.approvalJson},
                   error_message = #{row.errorMessage}, finished_at = #{row.finishedAt}
            WHERE id = #{row.id} AND status = #{expectedStatus}
              AND ((#{expectedApprovalJson} IS NULL AND approval_json IS NULL)
                   OR approval_json = #{expectedApprovalJson})
            """)
    int updateApprovalIfUnchanged(@Param("row") WorkflowRunStepRow row,
            @Param("expectedStatus") String expectedStatus,
            @Param("expectedApprovalJson") String expectedApprovalJson);

    @Select("SELECT " + COLUMNS + " FROM workflow_run_steps WHERE run_id = #{runId} ORDER BY step_index ASC")
    List<WorkflowRunStepRow> listByRun(@Param("runId") long runId);

    /** 列表页批量取步骤，避免逐条 run 各查一次（N+1）。 */
    @Select("<script>SELECT " + COLUMNS + " FROM workflow_run_steps WHERE run_id IN "
            + "<foreach collection='runIds' item='runId' open='(' separator=',' close=')'>#{runId}</foreach>"
            + " ORDER BY run_id ASC, step_index ASC</script>")
    List<WorkflowRunStepRow> listByRunIds(@Param("runIds") List<Long> runIds);

    @Select("SELECT " + COLUMNS + " FROM workflow_run_steps WHERE run_id = #{runId} AND step_index = #{stepIndex}")
    Optional<WorkflowRunStepRow> find(@Param("runId") long runId, @Param("stepIndex") int stepIndex);
}
