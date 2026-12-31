package io.github.xiaou61.plugento.observability.anomaly;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** run_anomalies 模块自有 mapper（业务库，与 eval_* 同 DataSource；ADR-0089）。 */
@Mapper
public interface RunAnomalyMapper {

    String VIEW_COLUMNS = """
            a.id, a.workspace_id, a.run_id, r.session_id, r.agent_profile_id, a.rule, a.severity, a.summary,
            a.evidence_json, a.detected_at, a.updated_at, r.status AS run_status, r.prompt_tokens,
            r.completion_tokens, r.started_at, r.finished_at
            """;

    @Select("""
            SELECT id, workspace_id, run_id, rule, severity, summary, evidence_json, detected_at, updated_at
            FROM run_anomalies WHERE run_id = #{runId}
            """)
    List<RunAnomalyRow> listByRunIdForSync(@Param("runId") long runId);

    @Insert("""
            INSERT INTO run_anomalies (workspace_id, run_id, rule, severity, summary, evidence_json,
                                       detected_at, updated_at)
            VALUES (#{workspaceId}, #{runId}, #{rule}, #{severity}, #{summary}, #{evidenceJson},
                    #{detectedAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(RunAnomalyRow row);

    @Update("""
            UPDATE run_anomalies SET severity = #{severity}, summary = #{summary},
                                     evidence_json = #{evidenceJson}, updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int update(RunAnomalyRow row);

    @Delete("DELETE FROM run_anomalies WHERE id = #{id}")
    int deleteById(@Param("id") long id);

    @Delete("DELETE FROM run_anomalies WHERE detected_at < #{cutoff}")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);

    @Delete("DELETE FROM run_anomalies WHERE NOT EXISTS (SELECT 1 FROM runs WHERE runs.id = run_anomalies.run_id)")
    int deleteOrphans();

    @Select("""
            <script>
            SELECT
            """ + VIEW_COLUMNS + """
            FROM run_anomalies a LEFT JOIN runs r ON r.id = a.run_id
            WHERE a.workspace_id = #{workspaceId}
            <if test="since != null">AND a.detected_at &gt;= #{since}</if>
            <if test="rule != null and rule != ''">AND a.rule = #{rule}</if>
            <if test="severity != null and severity != ''">AND a.severity = #{severity}</if>
            <if test="runIds != null and runIds.size() &gt; 0">
              AND a.run_id IN
              <foreach collection="runIds" item="runId" open="(" separator="," close=")">#{runId}</foreach>
            </if>
            ORDER BY a.detected_at DESC, a.id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<RunAnomalyRow> list(@Param("workspaceId") long workspaceId, @Param("since") Instant since,
            @Param("rule") String rule, @Param("severity") String severity,
            @Param("runIds") List<Long> runIds, @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM run_anomalies a
            WHERE a.workspace_id = #{workspaceId}
            <if test="since != null">AND a.detected_at &gt;= #{since}</if>
            <if test="rule != null and rule != ''">AND a.rule = #{rule}</if>
            <if test="severity != null and severity != ''">AND a.severity = #{severity}</if>
            <if test="runIds != null and runIds.size() &gt; 0">
              AND a.run_id IN
              <foreach collection="runIds" item="runId" open="(" separator="," close=")">#{runId}</foreach>
            </if>
            </script>
            """)
    long count(@Param("workspaceId") long workspaceId, @Param("since") Instant since,
            @Param("rule") String rule, @Param("severity") String severity,
            @Param("runIds") List<Long> runIds);

    @Select("SELECT " + VIEW_COLUMNS + """
             FROM run_anomalies a LEFT JOIN runs r ON r.id = a.run_id
            WHERE a.workspace_id = #{workspaceId} AND a.run_id = #{runId}
            ORDER BY CASE a.severity WHEN 'HIGH' THEN 0 WHEN 'WARN' THEN 1 ELSE 2 END, a.id ASC
            """)
    List<RunAnomalyRow> listByRunView(@Param("workspaceId") long workspaceId, @Param("runId") long runId);

    /** 治理中心（ADR-0105）：窗口内按 Agent 分组读取最近异常明细（按 detected_at 倒序，上限 limit 条）。 */
    @Select("""
            SELECT a.id, a.workspace_id, a.run_id, r.session_id, r.agent_profile_id, a.rule, a.severity, a.summary,
                   a.evidence_json, a.detected_at, a.updated_at, r.status AS run_status, r.prompt_tokens,
                   r.completion_tokens, r.started_at, r.finished_at
            FROM run_anomalies a JOIN runs r ON r.id = a.run_id
            WHERE a.workspace_id = #{workspaceId} AND a.detected_at >= #{since}
              AND r.agent_profile_id IS NOT NULL
            ORDER BY a.detected_at DESC, a.id DESC LIMIT #{limit}
            """)
    List<RunAnomalyRow> listRecentByAgent(@Param("workspaceId") long workspaceId, @Param("since") Instant since,
            @Param("limit") int limit);

    /** 监控大盘 byAgent 聚合的原始 Run 行（时间窗口内）。 */
    @Select("""
            SELECT r.agent_profile_id, r.status, r.prompt_tokens, r.started_at, r.finished_at
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId} AND r.started_at >= #{since}
            """)
    List<AgentRunStatRow> listRunRowsForAgentStats(@Param("workspaceId") long workspaceId,
            @Param("since") Instant since);

    /** 窗口内各 Agent 命中 HIGH/WARN 异常的去重 Run 数。 */
    @Select("""
            SELECT r.agent_profile_id, COUNT(DISTINCT a.run_id) AS anomalies
            FROM run_anomalies a
            JOIN runs r ON r.id = a.run_id
            JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId} AND a.detected_at >= #{since}
              AND a.severity IN ('HIGH', 'WARN')
            GROUP BY r.agent_profile_id
            """)
    List<AgentAnomalyCountRow> anomalyCountsByAgent(@Param("workspaceId") long workspaceId,
            @Param("since") Instant since);
}
