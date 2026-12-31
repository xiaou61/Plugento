package io.github.xiaou61.plugento.kernel.persistence;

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
public interface RunMapper {

    String COLUMNS = "id, session_id, agent_profile_id, agent_kind, external_runtime_id, harness_extension_id, "
            + "status, skill_key, initiator_user_id, error_code, error_message, prompt_tokens, completion_tokens, "
            + "started_at, finished_at";
    String OPEN = "('QUEUED','PENDING','RUNNING','WAITING_CONFIRMATION')";
    String RUNNING = "('PENDING','RUNNING','WAITING_CONFIRMATION')";

    @Insert("""
            INSERT INTO runs (session_id, agent_profile_id, agent_kind, external_runtime_id,
                              harness_extension_id, status, skill_key, initiator_user_id,
                              prompt_tokens, completion_tokens, started_at)
            VALUES (#{sessionId}, #{agentProfileId}, #{agentKind}, #{externalRuntimeId},
                    #{harnessExtensionId}, #{status}, #{skillKey}, #{initiatorUserId},
                    #{promptTokens}, #{completionTokens}, #{startedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(RunRow row);

    @Select("SELECT " + COLUMNS + " FROM runs WHERE id = #{id}")
    Optional<RunRow> findById(@Param("id") long id);

    /** Run 访问校验单次查询：Run + 所属会话所有者/工作区 + 当前用户成员角色（替代 Run/Session/成员三次查询）。 */
    @Select("""
            SELECT r.id, r.session_id, r.agent_profile_id, r.agent_kind, r.external_runtime_id, r.harness_extension_id,
                   r.status, r.skill_key, r.initiator_user_id, r.error_code, r.error_message, r.prompt_tokens,
                   r.completion_tokens, r.started_at, r.finished_at,
                   s.user_id AS session_owner_id, s.workspace_id AS session_workspace_id,
                   (SELECT sm.role FROM session_members sm WHERE sm.session_id = s.id AND sm.user_id = #{userId} LIMIT 1)
                       AS member_role
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE r.id = #{runId}
            """)
    Optional<RunAccessRow> findAccess(@Param("runId") long runId, @Param("userId") long userId);

    @Select("""
            SELECT r.id, r.session_id, r.agent_profile_id, r.agent_kind, r.external_runtime_id, r.harness_extension_id, r.status, r.skill_key,
                   r.initiator_user_id, r.error_code, r.error_message, r.prompt_tokens, r.completion_tokens,
                   r.started_at, r.finished_at,
                   (SELECT f.rating FROM run_feedback f WHERE f.run_id = r.id ORDER BY f.updated_at DESC LIMIT 1) AS feedback
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE r.id = #{id} AND s.workspace_id = #{workspaceId}
            """)
    Optional<RunRow> findByIdAndWorkspace(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM runs WHERE session_id = #{sessionId} AND status IN " + OPEN
            + " ORDER BY CASE WHEN status = 'QUEUED' THEN 1 ELSE 0 END, id ASC LIMIT 1")
    Optional<RunRow> findOpenBySession(@Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM runs WHERE session_id = #{sessionId} AND status IN " + RUNNING
            + " ORDER BY id ASC LIMIT 1")
    Optional<RunRow> findRunningBySession(@Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM runs WHERE session_id = #{sessionId} AND status = 'QUEUED' ORDER BY id ASC LIMIT 1")
    Optional<RunRow> findNextQueued(@Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM runs WHERE session_id = #{sessionId} AND status IN " + OPEN + " ORDER BY id ASC")
    List<RunRow> listOpenBySession(@Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM runs WHERE status IN " + OPEN + " ORDER BY id ASC")
    List<RunRow> listOpenRuns();

    /** 容量与背压（ADR-0098）：一次查询统计工作区活跃（PENDING/RUNNING/WAITING_CONFIRMATION）与排队（QUEUED）Run 数。 */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN r.status IN ('PENDING','RUNNING','WAITING_CONFIRMATION') THEN 1 ELSE 0 END), 0) AS active,
                   COALESCE(SUM(CASE WHEN r.status = 'PENDING' THEN 1 ELSE 0 END), 0) AS pending,
                   COALESCE(SUM(CASE WHEN r.status = 'RUNNING' THEN 1 ELSE 0 END), 0) AS running,
                   COALESCE(SUM(CASE WHEN r.status = 'WAITING_CONFIRMATION' THEN 1 ELSE 0 END), 0) AS waiting,
                   COALESCE(SUM(CASE WHEN r.status = 'QUEUED' THEN 1 ELSE 0 END), 0) AS queued
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId}
            """)
    java.util.Map<String, Object> countCapacityByWorkspace(@Param("workspaceId") long workspaceId);

    /** 监控大盘：一次查询统计 RUNNING 与 WAITING_CONFIRMATION 的 Run 数量。 */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN r.status = 'RUNNING' THEN 1 ELSE 0 END), 0) AS running,
                   COALESCE(SUM(CASE WHEN r.status = 'WAITING_CONFIRMATION' THEN 1 ELSE 0 END), 0) AS waiting
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId} AND r.status IN ('RUNNING', 'WAITING_CONFIRMATION')
            """)
    java.util.Map<String, Object> countOpenByStatus(@Param("workspaceId") long workspaceId);

    @Update("""
            UPDATE runs SET status = #{status}, error_code = #{errorCode}, error_message = #{errorMessage},
                            prompt_tokens = #{promptTokens}, completion_tokens = #{completionTokens},
                            finished_at = #{finishedAt}
            WHERE id = #{id} AND status IN ('QUEUED','PENDING','RUNNING','WAITING_CONFIRMATION')
            """)
    int updateFinished(@Param("id") long id,
            @Param("status") String status,
            @Param("errorCode") String errorCode,
            @Param("errorMessage") String errorMessage,
            @Param("promptTokens") Integer promptTokens,
            @Param("completionTokens") Integer completionTokens,
            @Param("finishedAt") Instant finishedAt);

    @Update("UPDATE runs SET status = #{status} WHERE id = #{id}")
    int updateStatus(@Param("id") long id, @Param("status") String status);

    /** 仅当当前状态等于 expected 时更新状态（用于确认等待/恢复运行的原子状态迁移）。 */
    @Update("UPDATE runs SET status = #{status} WHERE id = #{id} AND status = #{expected}")
    int updateStatusIf(@Param("id") long id, @Param("status") String status, @Param("expected") String expected);

    @Select("SELECT " + COLUMNS + " FROM runs WHERE session_id = #{sessionId} ORDER BY id DESC LIMIT 1")
    Optional<RunRow> findLatestBySession(@Param("sessionId") long sessionId);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId}
            <if test="status != null and status != ''">AND r.status = #{status}</if>
            <if test="sessionId != null">AND r.session_id = #{sessionId}</if>
            </script>
            """)
    long countByWorkspace(@Param("workspaceId") long workspaceId,
            @Param("status") String status, @Param("sessionId") Long sessionId);

    @Select("""
            <script>
            SELECT r.id, r.session_id, r.agent_profile_id, r.agent_kind, r.external_runtime_id, r.harness_extension_id, r.status, r.skill_key,
                   r.initiator_user_id, r.error_code, r.error_message, r.prompt_tokens, r.completion_tokens,
                   r.started_at, r.finished_at,
                   (SELECT f.rating FROM run_feedback f WHERE f.run_id = r.id ORDER BY f.updated_at DESC LIMIT 1) AS feedback
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId}
            <if test="status != null and status != ''">AND r.status = #{status}</if>
            <if test="sessionId != null">AND r.session_id = #{sessionId}</if>
            ORDER BY r.id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<RunRow> listPageByWorkspace(@Param("workspaceId") long workspaceId,
            @Param("status") String status, @Param("sessionId") Long sessionId,
            @Param("limit") int limit, @Param("offset") long offset);

    /** 运行异常巡检（ADR-0089）：按完成时间窗口与 id 游标读取指定状态的 Run。 */
    @Select("""
            <script>
            SELECT r.id, s.workspace_id, r.session_id, r.agent_profile_id, r.status, r.prompt_tokens,
                   r.completion_tokens, r.started_at, r.finished_at
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE r.status = #{status}
              AND r.finished_at IS NOT NULL
              AND r.finished_at &gt;= #{since} AND r.finished_at &lt; #{until}
              AND r.id &gt; #{afterId}
            <if test="workspaceId != null">AND s.workspace_id = #{workspaceId}</if>
            ORDER BY r.id ASC LIMIT #{limit}
            </script>
            """)
    List<RunInspectRow> listFinishedForInspect(@Param("workspaceId") Long workspaceId,
            @Param("status") String status, @Param("since") Instant since, @Param("until") Instant until,
            @Param("afterId") long afterId, @Param("limit") int limit);

    /** 在线抽样评测（ADR-0106）：按完成时间窗口与 id 倒序读取最新 Run。 */
    @Select("""
            <script>
            SELECT r.id, s.workspace_id, r.session_id, r.agent_profile_id, r.status, r.prompt_tokens,
                   r.completion_tokens, r.started_at, r.finished_at
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE r.status = #{status}
              AND r.finished_at IS NOT NULL
              AND r.finished_at &gt;= #{since} AND r.finished_at &lt; #{until}
              AND r.id &lt; #{beforeId}
            <if test="workspaceId != null">AND s.workspace_id = #{workspaceId}</if>
            ORDER BY r.id DESC LIMIT #{limit}
            </script>
            """)
    List<RunInspectRow> listFinishedForInspectDesc(@Param("workspaceId") Long workspaceId,
            @Param("status") String status, @Param("since") Instant since, @Param("until") Instant until,
            @Param("beforeId") long beforeId, @Param("limit") int limit);
}
