package io.github.xiaou61.plugento.knowledge.persistence;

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
public interface KnowledgeEvalSetMapper {

    String COLS = "id, workspace_id, kb_id, name, cases_json, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM knowledge_eval_sets WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "ORDER BY id DESC")
    List<KnowledgeEvalSetRow> listByBase(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);

    @Select("SELECT " + COLS + " FROM knowledge_eval_sets WHERE id = #{id} AND workspace_id = #{workspaceId} "
            + "AND kb_id = #{kbId}")
    Optional<KnowledgeEvalSetRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("kbId") long kbId);

    @Insert("""
            INSERT INTO knowledge_eval_sets (workspace_id, kb_id, name, cases_json, created_at, updated_at)
            VALUES (#{workspaceId}, #{kbId}, #{name}, #{casesJson}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeEvalSetRow row);

    @Update("UPDATE knowledge_eval_sets SET name = #{name}, cases_json = #{casesJson}, updated_at = #{updatedAt} "
            + "WHERE id = #{id} AND workspace_id = #{workspaceId} AND kb_id = #{kbId}")
    int update(KnowledgeEvalSetRow row);

    @Delete("DELETE FROM knowledge_eval_sets WHERE id = #{id} AND workspace_id = #{workspaceId} AND kb_id = #{kbId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("kbId") long kbId);
}
