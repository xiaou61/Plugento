package io.github.xiaou61.plugento.eval.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface EvalRunMapper {

    String COLS = "r.id, r.workspace_id, r.dataset_id, d.name AS dataset_name, r.agent_profile_id, r.triggered_by, "
            + "r.status, r.total_cases, r.passed_cases, r.avg_latency_ms, r.p95_latency_ms, r.avg_ttft_ms, "
            + "r.total_cost, r.tool_accuracy, r.avg_steps, r.redundant_calls, r.invalid_tool_rate, "
            + "r.avg_first_success_step, r.error_message, r.created_at, r.started_at, r.finished_at";

    @Insert("""
            INSERT INTO eval_runs (workspace_id, dataset_id, agent_profile_id, triggered_by, status,
                                   total_cases, passed_cases, created_at)
            VALUES (#{workspaceId}, #{datasetId}, #{agentProfileId}, #{triggeredBy}, #{status},
                    #{totalCases}, #{passedCases}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalRunRow row);

    @Update("""
            UPDATE eval_runs SET status = #{status}, total_cases = #{totalCases}, passed_cases = #{passedCases},
                   avg_latency_ms = #{avgLatencyMs}, p95_latency_ms = #{p95LatencyMs}, avg_ttft_ms = #{avgTtftMs},
                   total_cost = #{totalCost}, tool_accuracy = #{toolAccuracy}, avg_steps = #{avgSteps},
                   redundant_calls = #{redundantCalls}, invalid_tool_rate = #{invalidToolRate},
                   avg_first_success_step = #{avgFirstSuccessStep}, error_message = #{errorMessage},
                   started_at = #{startedAt}, finished_at = #{finishedAt}
            WHERE id = #{id}
            """)
    int update(EvalRunRow row);

    @Delete("DELETE FROM eval_runs WHERE workspace_id = #{workspaceId} AND dataset_id = #{datasetId}")
    int deleteByDataset(@Param("workspaceId") long workspaceId, @Param("datasetId") long datasetId);

    @Select("SELECT " + COLS + " FROM eval_runs r LEFT JOIN eval_datasets d ON d.id = r.dataset_id "
            + "WHERE r.id = #{id} AND r.workspace_id = #{workspaceId}")
    Optional<EvalRunRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("<script>SELECT " + COLS + " FROM eval_runs r LEFT JOIN eval_datasets d ON d.id = r.dataset_id "
            + "WHERE r.workspace_id = #{workspaceId} "
            + "<if test='datasetId != null'>AND r.dataset_id = #{datasetId} </if>"
            + "ORDER BY r.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<EvalRunRow> list(@Param("workspaceId") long workspaceId, @Param("datasetId") Long datasetId,
            @Param("offset") long offset, @Param("limit") int limit);

    @Select("<script>SELECT COUNT(*) FROM eval_runs r WHERE r.workspace_id = #{workspaceId} "
            + "<if test='datasetId != null'>AND r.dataset_id = #{datasetId} </if></script>")
    long count(@Param("workspaceId") long workspaceId, @Param("datasetId") Long datasetId);
}
