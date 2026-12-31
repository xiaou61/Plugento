package io.github.xiaou61.plugento.eval.persistence;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface EvalResultMapper {

    String COLS = "id, run_id, case_id, case_name, input_text, expected_text, actual_text, passed, latency_ms, "
            + "error_message, trajectory_json, created_at";

    @Insert("""
            INSERT INTO eval_results (run_id, case_id, case_name, input_text, expected_text, actual_text,
                                      passed, latency_ms, error_message, trajectory_json, created_at)
            VALUES (#{runId}, #{caseId}, #{caseName}, #{inputText}, #{expectedText}, #{actualText},
                    #{passed}, #{latencyMs}, #{errorMessage}, #{trajectoryJson}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalResultRow row);

    @Select("SELECT " + COLS + " FROM eval_results WHERE run_id = #{runId} ORDER BY id ASC")
    List<EvalResultRow> listByRun(@Param("runId") long runId);

    @Delete("DELETE FROM eval_results WHERE run_id IN (SELECT id FROM eval_runs WHERE workspace_id = #{workspaceId} "
            + "AND dataset_id = #{datasetId})")
    int deleteByDataset(@Param("workspaceId") long workspaceId, @Param("datasetId") long datasetId);
}
