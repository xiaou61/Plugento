package io.github.xiaou61.plugento.kernel.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface UsageRecordMapper {

    @Insert("""
            INSERT INTO usage_records (workspace_id, run_id, model, prompt_tokens, completion_tokens,
                                       cached_tokens, cost_amount, currency, ttft_ms, latency_ms, created_at)
            VALUES (#{workspaceId}, #{runId}, #{model}, #{promptTokens}, #{completionTokens},
                    #{cachedTokens}, #{costAmount}, #{currency}, #{ttftMs}, #{latencyMs}, #{createdAt})
            """)
    int insert(@Param("workspaceId") long workspaceId,
            @Param("runId") long runId,
            @Param("model") String model,
            @Param("promptTokens") int promptTokens,
            @Param("completionTokens") int completionTokens,
            @Param("cachedTokens") int cachedTokens,
            @Param("costAmount") BigDecimal costAmount,
            @Param("currency") String currency,
            @Param("ttftMs") Long ttftMs,
            @Param("latencyMs") long latencyMs,
            @Param("createdAt") Instant createdAt);

    /** 指定 Agent 在时间区间内的总 Token 用量（prompt + completion），用于月限额校验。 */
    @Select("""
            SELECT COALESCE(SUM(u.prompt_tokens + u.completion_tokens), 0)
            FROM usage_records u
            JOIN runs r ON r.id = u.run_id
            JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId}
              AND r.agent_profile_id = #{agentProfileId}
              AND u.created_at >= #{from} AND u.created_at < #{to}
            """)
    long sumTokensByAgentAndRange(@Param("workspaceId") long workspaceId,
            @Param("agentProfileId") long agentProfileId,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /** 指定 Agent + 指定用户在时间区间内的总 Token 用量（prompt + completion）。 */
    @Select("""
            SELECT COALESCE(SUM(u.prompt_tokens + u.completion_tokens), 0)
            FROM usage_records u
            JOIN runs r ON r.id = u.run_id
            JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId}
              AND r.agent_profile_id = #{agentProfileId}
              AND COALESCE(r.initiator_user_id, s.user_id) = #{userId}
              AND u.created_at >= #{from} AND u.created_at < #{to}
            """)
    long sumTokensByAgentAndUserAndRange(@Param("workspaceId") long workspaceId,
            @Param("agentProfileId") long agentProfileId,
            @Param("userId") long userId,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /** 指定会话（分支）的累计 Token 用量（prompt + completion），用于分支独立配额（ADR-0055）。 */
    @Select("""
            SELECT COALESCE(SUM(u.prompt_tokens + u.completion_tokens), 0)
            FROM usage_records u
            JOIN runs r ON r.id = u.run_id
            WHERE u.workspace_id = #{workspaceId} AND r.session_id = #{sessionId}
            """)
    long sumTokensBySession(@Param("workspaceId") long workspaceId, @Param("sessionId") long sessionId);

    @Select("SELECT COUNT(*) FROM usage_records WHERE workspace_id = #{workspaceId}")
    long countByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("""
            SELECT id, workspace_id, run_id, model, prompt_tokens, completion_tokens, cached_tokens,
                   cost_amount, currency, ttft_ms, latency_ms, created_at
            FROM usage_records WHERE workspace_id = #{workspaceId}
            ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}
            """)
    List<UsageRecordRow> listPageByWorkspace(@Param("workspaceId") long workspaceId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            SELECT COUNT(*) AS requests,
                   COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
                   COALESCE(SUM(completion_tokens), 0) AS completionTokens,
                   COALESCE(SUM(cached_tokens), 0) AS cachedTokens,
                   COALESCE(SUM(cost_amount), 0) AS totalCost,
                   COALESCE(AVG(latency_ms), 0) AS avgLatencyMs
            FROM usage_records WHERE workspace_id = #{workspaceId}
            """)
    UsageSummaryRow summaryByWorkspace(@Param("workspaceId") long workspaceId);

    /** 运行异常巡检（ADR-0089）：成本漂移基线，同工作区 + 同 Agent 近 N 天 COMPLETED Run 的 prompt_tokens。 */
    @Select("""
            <script>
            SELECT r.prompt_tokens
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId}
              AND r.status = 'COMPLETED'
              AND r.finished_at &gt;= #{since}
              AND r.prompt_tokens IS NOT NULL
            <choose>
              <when test="agentProfileId != null">AND r.agent_profile_id = #{agentProfileId}</when>
              <otherwise>AND r.agent_profile_id IS NULL</otherwise>
            </choose>
            ORDER BY r.id DESC LIMIT #{limit}
            </script>
            """)
    List<Integer> promptTokensByAgentSince(@Param("workspaceId") long workspaceId,
            @Param("agentProfileId") Long agentProfileId, @Param("since") Instant since,
            @Param("limit") int limit);

    /** 指定 Run 的每次模型调用用量（异常巡检证据）。 */
    @Select("""
            SELECT id, workspace_id, run_id, model, prompt_tokens, completion_tokens, cached_tokens,
                   cost_amount, currency, ttft_ms, latency_ms, created_at
            FROM usage_records WHERE run_id = #{runId} ORDER BY id ASC
            """)
    List<UsageRecordRow> listByRun(@Param("runId") long runId);
}
