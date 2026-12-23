package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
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
public interface SessionMapper {

    String COLUMNS = "id, workspace_id, user_id, agent_profile_id, agent_kind, external_runtime_id, title, "
            + "context_clear_message_id, created_at, updated_at";

    @Insert("""
            INSERT INTO sessions (workspace_id, user_id, agent_profile_id, agent_kind, external_runtime_id,
                                  title, created_at, updated_at)
            VALUES (#{workspaceId}, #{userId}, #{agentProfileId}, #{agentKind}, #{externalRuntimeId},
                    #{title}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SessionRow row);

    @Select("SELECT " + COLUMNS + " FROM sessions WHERE id = #{id} AND workspace_id = #{workspaceId} AND user_id = #{userId}")
    Optional<SessionRow> findOwned(@Param("id") long id,
            @Param("workspaceId") long workspaceId, @Param("userId") long userId);

    @Select("SELECT " + COLUMNS + " FROM sessions WHERE id = #{id}")
    Optional<SessionRow> findById(@Param("id") long id);

    @Select("SELECT COUNT(*) FROM sessions WHERE workspace_id = #{workspaceId} AND user_id = #{userId}")
    long countOwned(@Param("workspaceId") long workspaceId, @Param("userId") long userId);

    @Select("SELECT user_id FROM sessions WHERE id = #{id}")
    Long findUserIdById(@Param("id") long id);

    @Select("SELECT " + COLUMNS + " FROM sessions WHERE workspace_id = #{workspaceId} AND user_id = #{userId} "
            + "ORDER BY updated_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}")
    List<SessionRow> listOwnedPage(@Param("workspaceId") long workspaceId, @Param("userId") long userId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            SELECT COUNT(*) FROM sessions s
            WHERE s.workspace_id = #{workspaceId} AND s.user_id = #{userId}
              AND (LOCATE(#{q}, s.title) > 0
                   OR EXISTS (SELECT 1 FROM messages m WHERE m.session_id = s.id AND LOCATE(#{q}, m.content) > 0)
                   OR EXISTS (SELECT 1 FROM session_events e WHERE e.session_id = s.id AND LOCATE(#{q}, e.payload_json) > 0))
            """)
    long countSearch(@Param("workspaceId") long workspaceId, @Param("userId") long userId, @Param("q") String q);

    @Select("""
            SELECT s.id, s.workspace_id, s.user_id, s.agent_profile_id, s.agent_kind, s.external_runtime_id,
                   s.title, s.context_clear_message_id, s.created_at, s.updated_at
            FROM sessions s
            WHERE s.workspace_id = #{workspaceId} AND s.user_id = #{userId}
              AND (LOCATE(#{q}, s.title) > 0
                   OR EXISTS (SELECT 1 FROM messages m WHERE m.session_id = s.id AND LOCATE(#{q}, m.content) > 0)
                   OR EXISTS (SELECT 1 FROM session_events e WHERE e.session_id = s.id AND LOCATE(#{q}, e.payload_json) > 0))
            ORDER BY s.updated_at DESC, s.id DESC LIMIT #{limit} OFFSET #{offset}
            """)
    List<SessionRow> searchPage(@Param("workspaceId") long workspaceId, @Param("userId") long userId,
            @Param("q") String q, @Param("limit") int limit, @Param("offset") long offset);

    @Update("UPDATE sessions SET updated_at = #{updatedAt} WHERE id = #{id}")
    int touch(@Param("id") long id, @Param("updatedAt") Instant updatedAt);

    @Update("UPDATE sessions SET context_clear_message_id = #{messageId, jdbcType=BIGINT} WHERE id = #{sessionId}")
    int updateContextClear(@Param("sessionId") long sessionId, @Param("messageId") Long messageId);

    @Delete("DELETE FROM sessions WHERE id = #{id} AND workspace_id = #{workspaceId} AND user_id = #{userId}")
    int deleteOwned(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("userId") long userId);
}
