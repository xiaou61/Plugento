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

    String COLUMNS = "id, run_id, step_index, step_name, step_type, agent_profile_id, prompt_text, status, "
            + "session_id, child_run_id, output_text, error_message, started_at, finished_at";

    @Insert("""
            INSERT INTO workflow_run_steps (run_id, step_index, step_name, step_type, agent_profile_id, prompt_text,
                                            status)
            VALUES (#{runId}, #{stepIndex}, #{stepName}, #{stepType}, #{agentProfileId}, #{promptText}, #{status})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(WorkflowRunStepRow row);

    @Update("""
            UPDATE workflow_run_steps SET status = #{status}, session_id = #{sessionId},
                   child_run_id = #{childRunId}, output_text = #{outputText}, error_message = #{errorMessage},
                   started_at = #{startedAt}, finished_at = #{finishedAt}
            WHERE id = #{id}
            """)
    int update(WorkflowRunStepRow row);

    @Select("SELECT " + COLUMNS + " FROM workflow_run_steps WHERE run_id = #{runId} ORDER BY step_index ASC")
    List<WorkflowRunStepRow> listByRun(@Param("runId") long runId);

    @Select("SELECT " + COLUMNS + " FROM workflow_run_steps WHERE run_id = #{runId} AND step_index = #{stepIndex}")
    Optional<WorkflowRunStepRow> find(@Param("runId") long runId, @Param("stepIndex") int stepIndex);
}
