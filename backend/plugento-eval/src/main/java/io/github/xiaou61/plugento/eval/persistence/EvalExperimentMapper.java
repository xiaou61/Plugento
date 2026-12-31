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
public interface EvalExperimentMapper {

    String COLS = "e.id, e.workspace_id, e.dataset_id, d.name AS dataset_name, e.name, e.status, "
            + "e.variant_a_json, e.variant_b_json, e.run_a_id, e.run_b_id, e.total_cases, e.wins_a, e.wins_b, "
            + "e.ties, e.win_rate_a, e.win_rate_b, e.cost_a, e.cost_b, e.cost_diff, e.error_message, "
            + "e.created_by, e.created_at, e.started_at, e.finished_at";

    @Insert("""
            INSERT INTO eval_experiments (workspace_id, dataset_id, name, status, variant_a_json, variant_b_json,
                                          created_by, created_at)
            VALUES (#{workspaceId}, #{datasetId}, #{name}, #{status}, #{variantAJson}, #{variantBJson},
                    #{createdBy}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalExperimentRow row);

    @Update("""
            UPDATE eval_experiments SET status = #{status}, run_a_id = #{runAId}, run_b_id = #{runBId},
                   total_cases = #{totalCases}, wins_a = #{winsA}, wins_b = #{winsB}, ties = #{ties},
                   win_rate_a = #{winRateA}, win_rate_b = #{winRateB}, cost_a = #{costA}, cost_b = #{costB},
                   cost_diff = #{costDiff}, error_message = #{errorMessage}, started_at = #{startedAt},
                   finished_at = #{finishedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(EvalExperimentRow row);

    @Select("SELECT " + COLS + " FROM eval_experiments e LEFT JOIN eval_datasets d ON d.id = e.dataset_id "
            + "WHERE e.id = #{id} AND e.workspace_id = #{workspaceId}")
    Optional<EvalExperimentRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM eval_experiments e LEFT JOIN eval_datasets d ON d.id = e.dataset_id "
            + "WHERE e.workspace_id = #{workspaceId} ORDER BY e.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<EvalExperimentRow> list(@Param("workspaceId") long workspaceId, @Param("offset") long offset,
            @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM eval_experiments WHERE workspace_id = #{workspaceId}")
    long count(@Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM eval_experiments WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM eval_experiments WHERE workspace_id = #{workspaceId} AND dataset_id = #{datasetId}")
    int deleteByDataset(@Param("workspaceId") long workspaceId, @Param("datasetId") long datasetId);
}
