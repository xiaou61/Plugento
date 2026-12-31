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
public interface EvalAnnotationMapper {

    String COLS = "id, workspace_id, source_type, source_id, run_id, title, input_text, actual_text, note, "
            + "tags_json, status, assignee_id, created_by, created_at, updated_at";

    @Select("<script>SELECT " + COLS + " FROM eval_annotations WHERE workspace_id = #{workspaceId} "
            + "<if test=\"status != null and status != ''\">AND status = #{status}</if> "
            + "ORDER BY id DESC</script>")
    List<EvalAnnotationRow> list(@Param("workspaceId") long workspaceId, @Param("status") String status);

    @Select("SELECT " + COLS + " FROM eval_annotations WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<EvalAnnotationRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM eval_annotations WHERE workspace_id = #{workspaceId} "
            + "AND source_type = #{sourceType} AND source_id = #{sourceId} ORDER BY id ASC LIMIT 1")
    EvalAnnotationRow findBySource(@Param("workspaceId") long workspaceId, @Param("sourceType") String sourceType,
            @Param("sourceId") long sourceId);

    @Insert("""
            INSERT INTO eval_annotations (workspace_id, source_type, source_id, run_id, title, input_text,
                                          actual_text, note, tags_json, status, assignee_id, created_by,
                                          created_at, updated_at)
            VALUES (#{workspaceId}, #{sourceType}, #{sourceId}, #{runId}, #{title}, #{inputText},
                    #{actualText}, #{note}, #{tagsJson}, #{status}, #{assigneeId}, #{createdBy},
                    #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalAnnotationRow row);

    @Update("""
            UPDATE eval_annotations SET note = #{note}, tags_json = #{tagsJson}, status = #{status},
                   assignee_id = #{assigneeId}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(EvalAnnotationRow row);

    @Delete("DELETE FROM eval_annotations WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM eval_annotations WHERE workspace_id = #{workspaceId} AND source_type = #{sourceType} "
            + "AND source_id = #{sourceId}")
    int deleteBySource(@Param("workspaceId") long workspaceId, @Param("sourceType") String sourceType,
            @Param("sourceId") long sourceId);
}
