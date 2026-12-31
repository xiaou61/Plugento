package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MemoryMapper {

    String COLS = "id, workspace_id, agent_profile_id, user_id, title, content, status, source, "
            + "source_session_id, created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM agent_memories WHERE workspace_id = #{workspaceId} AND status = 'ACTIVE' "
            + "AND (user_id IS NULL OR user_id = #{userId}) ORDER BY updated_at DESC, id DESC LIMIT 50")
    List<MemoryRow> listVisible(@Param("workspaceId") long workspaceId, @Param("userId") long userId);

    @Select("""
            <script>
            SELECT id, workspace_id, agent_profile_id, user_id, title, content, status, source, source_session_id,
                   created_by, created_at, updated_at
            FROM agent_memories
            WHERE workspace_id = #{workspaceId} AND status = 'ACTIVE'
              AND (user_id IS NULL OR user_id = #{userId})
              <if test="agentProfileId != null">AND (agent_profile_id IS NULL OR agent_profile_id = #{agentProfileId})</if>
              <if test="agentProfileId == null">AND agent_profile_id IS NULL</if>
            ORDER BY updated_at DESC, id DESC LIMIT 20
            </script>
            """)
    List<MemoryRow> listForContext(@Param("workspaceId") long workspaceId, @Param("userId") long userId,
            @Param("agentProfileId") Long agentProfileId);

    @Select("SELECT " + COLS + " FROM agent_memories WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<MemoryRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO agent_memories (workspace_id, agent_profile_id, user_id, title, content, status, source,
                                        source_session_id, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{agentProfileId}, #{userId}, #{title}, #{content}, #{status}, #{source},
                    #{sourceSessionId}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(MemoryRow row);

    @Update("""
            UPDATE agent_memories SET title = #{title}, content = #{content}, source = #{source},
                   updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateContent(MemoryRow row);

    @Update("UPDATE agent_memories SET status = #{status}, updated_at = #{updatedAt} WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int updateStatus(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("updatedAt") Instant updatedAt);

    @Update("UPDATE agent_memories SET status = 'DELETED', updated_at = #{updatedAt} WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int softDelete(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("updatedAt") Instant updatedAt);
}
