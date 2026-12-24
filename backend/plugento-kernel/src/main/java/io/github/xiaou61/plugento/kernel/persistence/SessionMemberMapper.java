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

/**
 * 会话共享成员（session_members）。显示名与工作区成员有效性直接只读 users/memberships
 * （同一业务库，ADR-0034 收口在内核 SessionAccess，不向 web/knowledge 暴露表访问）。
 */
@Mapper
public interface SessionMemberMapper {

    String COLUMNS = "id, session_id, user_id, role, invited_by, created_at, updated_at";

    @Insert("""
            INSERT INTO session_members (session_id, user_id, role, invited_by, created_at, updated_at)
            VALUES (#{sessionId}, #{userId}, #{role}, #{invitedBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SessionMemberRow row);

    @Select("SELECT " + COLUMNS + " FROM session_members WHERE session_id = #{sessionId} AND user_id = #{userId}")
    Optional<SessionMemberRow> findBySessionAndUser(@Param("sessionId") long sessionId, @Param("userId") long userId);

    @Select("SELECT sm.id, sm.session_id, sm.user_id, sm.role, sm.invited_by, sm.created_at, sm.updated_at, "
            + "u.display_name AS display_name "
            + "FROM session_members sm LEFT JOIN users u ON u.id = sm.user_id "
            + "WHERE sm.session_id = #{sessionId} ORDER BY sm.id ASC")
    List<SessionMemberRow> listBySession(@Param("sessionId") long sessionId);

    @Select("SELECT COUNT(*) FROM session_members WHERE session_id = #{sessionId}")
    int countBySession(@Param("sessionId") long sessionId);

    @Update("UPDATE session_members SET role = #{role}, updated_at = #{updatedAt} "
            + "WHERE session_id = #{sessionId} AND user_id = #{userId}")
    int updateRole(@Param("sessionId") long sessionId, @Param("userId") long userId,
            @Param("role") String role, @Param("updatedAt") Instant updatedAt);

    @Delete("DELETE FROM session_members WHERE session_id = #{sessionId} AND user_id = #{userId}")
    int deleteBySessionAndUser(@Param("sessionId") long sessionId, @Param("userId") long userId);

    @Delete("DELETE FROM session_members WHERE session_id = #{sessionId}")
    int deleteBySession(@Param("sessionId") long sessionId);

    /** 目标用户是本工作区 ACTIVE 成员时返回显示名，否则返回 null。 */
    @Select("""
            SELECT u.display_name FROM memberships m JOIN users u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND m.user_id = #{userId} AND u.status = 'ACTIVE'
            """)
    String findActiveMemberDisplayName(@Param("workspaceId") long workspaceId, @Param("userId") long userId);
}
