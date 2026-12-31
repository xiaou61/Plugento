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

/** agent_memory_reviews 持久化（业务库，ADR-0103）。 */
@Mapper
public interface MemoryReviewMapper {

    String COLS = "id, workspace_id, memory_id, change_type, title, content, agent_profile_id, source, "
            + "source_session_id, requested_by, state, reviewed_by, reviewed_at, created_at, updated_at";

    @Insert("""
            INSERT INTO agent_memory_reviews (workspace_id, memory_id, change_type, title, content,
                                              agent_profile_id, source, source_session_id, requested_by,
                                              state, created_at, updated_at)
            VALUES (#{workspaceId}, #{memoryId}, #{changeType}, #{title}, #{content}, #{agentProfileId},
                    #{source}, #{sourceSessionId}, #{requestedBy}, #{state}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(MemoryReviewRow row);

    @Select("SELECT " + COLS + " FROM agent_memory_reviews WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<MemoryReviewRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("""
            <script>
            SELECT\s""" + COLS + """
            FROM agent_memory_reviews
            WHERE workspace_id = #{workspaceId}
            <if test="state != null and state != ''">AND state = #{state}</if>
            ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<MemoryReviewRow> list(@Param("workspaceId") long workspaceId, @Param("state") String state,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM agent_memory_reviews
            WHERE workspace_id = #{workspaceId}
            <if test="state != null and state != ''">AND state = #{state}</if>
            </script>
            """)
    long count(@Param("workspaceId") long workspaceId, @Param("state") String state);

    @Update("""
            UPDATE agent_memory_reviews SET state = #{state}, reviewed_by = #{reviewedBy},
                   reviewed_at = #{reviewedAt}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateState(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("state") String state,
            @Param("reviewedBy") long reviewedBy, @Param("reviewedAt") Instant reviewedAt,
            @Param("updatedAt") Instant updatedAt);
}
