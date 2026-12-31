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
            + "context_clear_message_id, chat_heard_event_id, parent_session_id, base_event_id, branch_status, "
            + "merged_at, branch_token_limit_m, created_at, updated_at";

    /** 「我的 + 共享给我的」可见会话条件（ADR-0034；跨工作区协作下不按会话工作区过滤）。 */
    String VISIBLE = "(s.user_id = #{userId} OR EXISTS "
            + "(SELECT 1 FROM session_members sm WHERE sm.session_id = s.id AND sm.user_id = #{userId}))";

    String SEARCH_MATCH = "(POSITION(LOWER(#{q}) IN LOWER(s.title)) > 0 "
            + "OR EXISTS (SELECT 1 FROM messages m WHERE m.session_id = s.id "
            + "AND POSITION(LOWER(#{q}) IN LOWER(m.content)) > 0) "
            + "OR EXISTS (SELECT 1 FROM session_events e WHERE e.session_id = s.id "
            + "AND POSITION(LOWER(#{q}) IN LOWER(e.payload_json)) > 0))";

    /** 会话视图附带列：所有者显示名、成员总数（含 Owner）、当前请求者角色。 */
    String VIEW_COLUMNS = "s.id, s.workspace_id, s.user_id, s.agent_profile_id, s.agent_kind, s.external_runtime_id, "
            + "s.title, s.context_clear_message_id, s.chat_heard_event_id, s.parent_session_id, s.base_event_id, "
            + "s.branch_status, s.merged_at, s.branch_token_limit_m, s.created_at, s.updated_at, "
            + "u.display_name AS owner_name, "
            + "(SELECT COUNT(*) FROM session_members sc WHERE sc.session_id = s.id) + 1 AS member_count, "
            + "CASE WHEN s.user_id = #{userId} THEN 'OWNER' ELSE "
            + "(SELECT sr.role FROM session_members sr WHERE sr.session_id = s.id AND sr.user_id = #{userId} LIMIT 1) END AS my_role";

    @Insert("""
            INSERT INTO sessions (workspace_id, user_id, agent_profile_id, agent_kind, external_runtime_id,
                                  title, parent_session_id, base_event_id, branch_status, merged_at,
                                  branch_token_limit_m, created_at, updated_at)
            VALUES (#{workspaceId}, #{userId}, #{agentProfileId}, #{agentKind}, #{externalRuntimeId},
                    #{title}, #{parentSessionId}, #{baseEventId}, #{branchStatus}, #{mergedAt},
                    #{branchTokenLimitM}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SessionRow row);

    @Select("SELECT " + COLUMNS + " FROM sessions WHERE id = #{id}")
    Optional<SessionRow> findById(@Param("id") long id);

    @Select("SELECT user_id FROM sessions WHERE id = #{id}")
    Long findUserIdById(@Param("id") long id);

    @Select("SELECT workspace_id FROM sessions WHERE id = #{id}")
    Long findWorkspaceIdById(@Param("id") long id);

    @Select("SELECT workspace_id FROM memberships WHERE user_id = #{userId} ORDER BY id ASC LIMIT 1")
    Long findWorkspaceIdByUserId(@Param("userId") long userId);

    @Select("SELECT display_name FROM users WHERE id = #{id}")
    String findUserDisplayName(@Param("id") long id);

    @Select("SELECT role FROM memberships WHERE workspace_id = #{workspaceId} AND user_id = #{userId} LIMIT 1")
    String findMemberRole(@Param("workspaceId") long workspaceId, @Param("userId") long userId);

    @Select("SELECT COUNT(*) FROM sessions s WHERE " + VISIBLE)
    long countVisible(@Param("workspaceId") long workspaceId, @Param("userId") long userId);

    @Select("SELECT " + VIEW_COLUMNS + " FROM sessions s LEFT JOIN users u ON u.id = s.user_id WHERE " + VISIBLE
            + " ORDER BY s.updated_at DESC, s.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<SessionRow> listVisiblePage(@Param("workspaceId") long workspaceId, @Param("userId") long userId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM sessions s WHERE " + VISIBLE + " AND " + SEARCH_MATCH)
    long countSearch(@Param("workspaceId") long workspaceId, @Param("userId") long userId, @Param("q") String q);

    @Select("SELECT " + VIEW_COLUMNS + " FROM sessions s LEFT JOIN users u ON u.id = s.user_id WHERE " + VISIBLE
            + " AND " + SEARCH_MATCH + " ORDER BY s.updated_at DESC, s.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<SessionRow> searchPage(@Param("workspaceId") long workspaceId, @Param("userId") long userId,
            @Param("q") String q, @Param("limit") int limit, @Param("offset") long offset);

    @Update("UPDATE sessions SET updated_at = #{updatedAt} WHERE id = #{id}")
    int touch(@Param("id") long id, @Param("updatedAt") Instant updatedAt);

    /** 转移会话所有者（sessions.user_id）。 */
    @Update("UPDATE sessions SET user_id = #{userId}, updated_at = #{updatedAt} WHERE id = #{sessionId}")
    int updateOwner(@Param("sessionId") long sessionId, @Param("userId") long userId,
            @Param("updatedAt") Instant updatedAt);

    @Update("UPDATE sessions SET context_clear_message_id = #{messageId, jdbcType=BIGINT} WHERE id = #{sessionId}")
    int updateContextClear(@Param("sessionId") long sessionId, @Param("messageId") Long messageId);

    /** 直接设置 Agent 已听聊天水位（reset/compact/rewind/fork 使用）。 */
    @Update("UPDATE sessions SET chat_heard_event_id = #{eventId, jdbcType=BIGINT} WHERE id = #{id}")
    int updateChatHeard(@Param("id") long id, @Param("eventId") Long eventId);

    /** Run 进入执行后原子前推水位：只增不减（ADR-0034）。 */
    @Update("UPDATE sessions SET chat_heard_event_id = #{eventId} WHERE id = #{id} "
            + "AND (chat_heard_event_id IS NULL OR chat_heard_event_id < #{eventId})")
    int advanceChatHeard(@Param("id") long id, @Param("eventId") long eventId);

    /** 采纳分支：仅 ACTIVE 分支可原子迁移为 MERGED（并发重复采纳只成功一次）。 */
    @Update("UPDATE sessions SET branch_status = 'MERGED', merged_at = #{mergedAt}, updated_at = #{mergedAt} "
            + "WHERE id = #{id} AND branch_status = 'ACTIVE'")
    int markBranchMerged(@Param("id") long id, @Param("mergedAt") Instant mergedAt);

    /** 删除主线会话时解除直接子分支的父子关系，使其成为普通独立会话（ADR-0054）。 */
    @Update("UPDATE sessions SET parent_session_id = NULL, base_event_id = NULL, branch_status = NULL, "
            + "merged_at = NULL, branch_token_limit_m = NULL WHERE parent_session_id = #{parentId}")
    int detachChildBranches(@Param("parentId") long parentId);

    /** 设置/清空分支独立 Token 配额（ADR-0055）。 */
    @Update("UPDATE sessions SET branch_token_limit_m = #{limitM, jdbcType=DECIMAL}, updated_at = #{updatedAt} "
            + "WHERE id = #{id} AND parent_session_id IS NOT NULL")
    int updateBranchQuota(@Param("id") long id, @Param("limitM") java.math.BigDecimal limitM,
            @Param("updatedAt") Instant updatedAt);

    /** 某个会话的直接子分支（ADR-0055 成员传播/嵌套分支）。 */
    @Select("SELECT " + COLUMNS + " FROM sessions WHERE parent_session_id = #{parentId} ORDER BY id ASC")
    List<SessionRow> listChildSessions(@Param("parentId") long parentId);

    @Delete("DELETE FROM sessions WHERE id = #{id} AND workspace_id = #{workspaceId} AND user_id = #{userId}")
    int deleteOwned(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("userId") long userId);
}
