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
public interface KnowledgeBaseMapper {

    String COLS = "id, workspace_id, kb_key, name, description, enabled, embedding_profile_id, created_by, "
            + "created_at, updated_at";

    @Select("SELECT " + COLS + " FROM knowledge_bases WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<KnowledgeBaseRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM knowledge_bases WHERE workspace_id = #{workspaceId} AND kb_key = #{kbKey}")
    Optional<KnowledgeBaseRow> findByKey(@Param("workspaceId") long workspaceId, @Param("kbKey") String kbKey);

    @Select("SELECT " + COLS + " FROM knowledge_bases WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<KnowledgeBaseRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT COUNT(*) FROM knowledge_bases WHERE workspace_id = #{workspaceId} "
            + "AND embedding_profile_id = #{profileId}")
    long countByEmbeddingProfile(@Param("workspaceId") long workspaceId, @Param("profileId") long profileId);

    @Insert("""
            INSERT INTO knowledge_bases (workspace_id, kb_key, name, description, enabled, embedding_profile_id,
                                         created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{kbKey}, #{name}, #{description}, #{enabled}, #{embeddingProfileId},
                    #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeBaseRow row);

    @Update("""
            UPDATE knowledge_bases SET name = #{name}, description = #{description}, enabled = #{enabled},
                   embedding_profile_id = #{embeddingProfileId}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(KnowledgeBaseRow row);

    @Delete("DELETE FROM knowledge_bases WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
