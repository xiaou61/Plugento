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
public interface EvalCaseMapper {

    String COLS = "id, dataset_id, workspace_id, name, input_text, expected_text, match_mode, "
            + "expected_tools_json, follow_ups_json, mock_responses_json, created_at";

    @Select("SELECT " + COLS + " FROM eval_cases WHERE workspace_id = #{workspaceId} AND dataset_id = #{datasetId} "
            + "ORDER BY id ASC")
    List<EvalCaseRow> list(@Param("workspaceId") long workspaceId, @Param("datasetId") long datasetId);

    @Select("SELECT COUNT(*) FROM eval_cases WHERE workspace_id = #{workspaceId} AND dataset_id = #{datasetId}")
    int count(@Param("workspaceId") long workspaceId, @Param("datasetId") long datasetId);

    @Select("SELECT " + COLS + " FROM eval_cases WHERE id = #{id} AND workspace_id = #{workspaceId} "
            + "AND dataset_id = #{datasetId}")
    Optional<EvalCaseRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("datasetId") long datasetId);

    @Insert("""
            INSERT INTO eval_cases (dataset_id, workspace_id, name, input_text, expected_text, match_mode,
                                    expected_tools_json, follow_ups_json, mock_responses_json, created_at)
            VALUES (#{datasetId}, #{workspaceId}, #{name}, #{inputText}, #{expectedText}, #{matchMode},
                    #{expectedToolsJson}, #{followUpsJson}, #{mockResponsesJson}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalCaseRow row);

    @Update("""
            UPDATE eval_cases SET name = #{name}, input_text = #{inputText}, expected_text = #{expectedText},
                   match_mode = #{matchMode}, expected_tools_json = #{expectedToolsJson},
                   follow_ups_json = #{followUpsJson}, mock_responses_json = #{mockResponsesJson}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND dataset_id = #{datasetId}
            """)
    int update(EvalCaseRow row);

    @Delete("DELETE FROM eval_cases WHERE id = #{id} AND workspace_id = #{workspaceId} AND dataset_id = #{datasetId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("datasetId") long datasetId);

    @Delete("DELETE FROM eval_cases WHERE workspace_id = #{workspaceId} AND dataset_id = #{datasetId}")
    int deleteByDataset(@Param("workspaceId") long workspaceId, @Param("datasetId") long datasetId);
}
