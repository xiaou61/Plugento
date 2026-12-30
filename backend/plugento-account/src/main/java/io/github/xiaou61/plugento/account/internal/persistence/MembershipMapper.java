package io.github.xiaou61.plugento.account.internal.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MembershipMapper {

    @Select("""
            SELECT id, workspace_id, user_id, role
            FROM memberships WHERE user_id = #{userId} ORDER BY id ASC LIMIT 1
            """)
    Optional<MembershipRow> findFirstByUser(@Param("userId") long userId);

    @Select("""
            SELECT id, workspace_id, user_id, role
            FROM memberships WHERE user_id = #{userId} AND workspace_id = #{workspaceId} LIMIT 1
            """)
    Optional<MembershipRow> findByUserAndWorkspace(@Param("userId") long userId,
            @Param("workspaceId") long workspaceId);

    @Select("SELECT COUNT(*) FROM memberships WHERE workspace_id = #{workspaceId}")
    long countMembers(@Param("workspaceId") long workspaceId);

    @Select("""
            SELECT m.user_id AS userId, u.username AS username, u.display_name AS displayName, m.role AS role
            FROM memberships m JOIN users u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} ORDER BY m.id ASC LIMIT #{limit} OFFSET #{offset}
            """)
    List<MemberRow> listMembers(@Param("workspaceId") long workspaceId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT m.user_id AS userId, u.username AS username, u.display_name AS displayName, m.role AS role
            FROM memberships m JOIN users u ON u.id = m.user_id
            WHERE m.workspace_id = #{workspaceId} AND u.status = 'ACTIVE'
            <if test="keyword != null and keyword != ''">
              AND (POSITION(LOWER(#{keyword}) IN LOWER(u.display_name)) > 0
                   OR POSITION(LOWER(#{keyword}) IN LOWER(u.username)) > 0)
            </if>
            ORDER BY u.display_name ASC, m.user_id ASC LIMIT #{limit}
            </script>
            """)
    List<MemberRow> searchDirectory(@Param("workspaceId") long workspaceId, @Param("keyword") String keyword,
            @Param("limit") int limit);

    @Select("""
            <script>
            SELECT u.id AS userId, u.username AS username, u.display_name AS displayName, '' AS role
            FROM users u
            WHERE u.status = 'ACTIVE'
            <if test="keyword != null and keyword != ''">
              AND (POSITION(LOWER(#{keyword}) IN LOWER(u.display_name)) > 0
                   OR POSITION(LOWER(#{keyword}) IN LOWER(u.username)) > 0)
            </if>
            ORDER BY u.display_name ASC, u.id ASC LIMIT #{limit}
            </script>
            """)
    List<MemberRow> searchAllActiveUsers(@Param("keyword") String keyword, @Param("limit") int limit);

    @Insert("""
            INSERT INTO memberships (workspace_id, user_id, role, created_at)
            VALUES (#{workspaceId}, #{userId}, #{role}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(MembershipRow row);

    @Delete("DELETE FROM memberships WHERE workspace_id = #{workspaceId} AND user_id = #{userId}")
    int deleteByWorkspaceAndUser(@Param("workspaceId") long workspaceId, @Param("userId") long userId);
}
