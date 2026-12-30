package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AuditLogMapper {

    @Insert("""
            INSERT INTO audit_logs (workspace_id, actor_id, actor_username, actor_display_name, actor_role,
                                    action, description, http_method, path, request_json, changes_json,
                                    target_type, target_id, status_code, success, error_message, ip, user_agent, created_at)
            VALUES (#{workspaceId}, #{actorId}, #{actorUsername}, #{actorDisplayName}, #{actorRole},
                    #{action}, #{description}, #{httpMethod}, #{path}, #{requestJson}, #{changesJson},
                    #{targetType}, #{targetId}, #{statusCode}, #{success}, #{errorMessage}, #{ip}, #{userAgent}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AuditLogRow row);

    @Select("""
            <script>
            SELECT COUNT(*) FROM audit_logs
            WHERE (workspace_id = #{workspaceId} OR workspace_id = 0)
            <if test="keyword != null and keyword != ''">
              AND (actor_username LIKE CONCAT('%', #{keyword}, '%')
                   OR actor_display_name LIKE CONCAT('%', #{keyword}, '%')
                   OR description LIKE CONCAT('%', #{keyword}, '%')
                   OR action LIKE CONCAT('%', #{keyword}, '%')
                   OR path LIKE CONCAT('%', #{keyword}, '%')
                   OR target_id LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="action != null and action != ''">AND action = #{action}</if>
            <if test="success != null">AND success = #{success}</if>
            </script>
            """)
    long countPage(@Param("workspaceId") long workspaceId,
            @Param("keyword") String keyword,
            @Param("action") String action,
            @Param("success") Boolean success);

    @Select("""
            <script>
            SELECT id, workspace_id, actor_id, actor_username, actor_display_name, actor_role,
                   action, description, http_method, path, request_json, changes_json,
                   target_type, target_id, status_code, success, error_message, ip, user_agent, created_at
            FROM audit_logs
            WHERE (workspace_id = #{workspaceId} OR workspace_id = 0)
            <if test="keyword != null and keyword != ''">
              AND (actor_username LIKE CONCAT('%', #{keyword}, '%')
                   OR actor_display_name LIKE CONCAT('%', #{keyword}, '%')
                   OR description LIKE CONCAT('%', #{keyword}, '%')
                   OR action LIKE CONCAT('%', #{keyword}, '%')
                   OR path LIKE CONCAT('%', #{keyword}, '%')
                   OR target_id LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="action != null and action != ''">AND action = #{action}</if>
            <if test="success != null">AND success = #{success}</if>
            ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AuditLogRow> listPage(@Param("workspaceId") long workspaceId,
            @Param("keyword") String keyword,
            @Param("action") String action,
            @Param("success") Boolean success,
            @Param("limit") int limit,
            @Param("offset") long offset);

    /**
     * 按 Run 回查审计日志：拆成两个走索引的分支（target 索引 / action 索引）再合并，
     * 避免 OR 条件退化为按主键倒序全表扫描（旧 Run 的记录要靠后扫描几千行才能凑够）。
     */
    @Select("""
            SELECT id, workspace_id, actor_id, actor_username, actor_display_name, actor_role,
                   action, description, http_method, path, request_json, changes_json,
                   target_type, target_id, status_code, success, error_message, ip, user_agent, created_at
            FROM (
                SELECT id, workspace_id, actor_id, actor_username, actor_display_name, actor_role,
                       action, description, http_method, path, request_json, changes_json,
                       target_type, target_id, status_code, success, error_message, ip, user_agent, created_at
                FROM audit_logs
                WHERE workspace_id IN (0, #{workspaceId}) AND target_type = 'run' AND target_id = #{runId}
                UNION
                SELECT id, workspace_id, actor_id, actor_username, actor_display_name, actor_role,
                       action, description, http_method, path, request_json, changes_json,
                       target_type, target_id, status_code, success, error_message, ip, user_agent, created_at
                FROM audit_logs
                WHERE workspace_id IN (0, #{workspaceId}) AND action = 'run.start'
                  AND path = CONCAT('/api/v1/sessions/', #{sessionId}, '/runs')
            ) matched
            ORDER BY id DESC LIMIT 50
            """)
    List<AuditLogRow> listForRun(@Param("workspaceId") long workspaceId,
            @Param("sessionId") long sessionId,
            @Param("runId") long runId);

    @Select("""
            <script>
            SELECT id, workspace_id, actor_id, actor_username, actor_display_name, actor_role,
                   action, description, http_method, path, request_json, changes_json,
                   target_type, target_id, status_code, success, error_message, ip, user_agent, created_at
            FROM audit_logs
            WHERE (workspace_id = #{workspaceId} OR workspace_id = 0)
            <if test="keyword != null">
              AND (actor_username LIKE CONCAT('%', #{keyword}, '%')
                   OR actor_display_name LIKE CONCAT('%', #{keyword}, '%')
                   OR description LIKE CONCAT('%', #{keyword}, '%')
                   OR action LIKE CONCAT('%', #{keyword}, '%')
                   OR path LIKE CONCAT('%', #{keyword}, '%')
                   OR target_id LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="action != null">AND action = #{action}</if>
            <if test="success != null">AND success = #{success}</if>
            <if test="actor != null">
              AND (actor_username LIKE CONCAT('%', #{actor}, '%')
                   OR actor_display_name LIKE CONCAT('%', #{actor}, '%'))
            </if>
            <if test="targetType != null">AND target_type = #{targetType}</if>
            <if test="targetId != null">AND target_id = #{targetId}</if>
            <if test="from != null">AND created_at &gt;= #{from}</if>
            <if test="to != null">AND created_at &lt; #{to}</if>
            ORDER BY id DESC LIMIT #{limit}
            </script>
            """)
    List<AuditLogRow> listForExport(@Param("workspaceId") long workspaceId,
            @Param("keyword") String keyword,
            @Param("action") String action,
            @Param("success") Boolean success,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("actor") String actor,
            @Param("targetType") String targetType,
            @Param("targetId") String targetId,
            @Param("limit") int limit);

    @Delete("DELETE FROM audit_logs WHERE created_at < #{cutoff}")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
