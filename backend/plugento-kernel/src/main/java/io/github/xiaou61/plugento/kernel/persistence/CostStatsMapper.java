package io.github.xiaou61.plugento.kernel.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 成本归因与预算用量聚合（ADR-0093）：只读 usage_records 及其 run/session/agent/user 关联。 */
@Mapper
public interface CostStatsMapper {

    @Select("""
            SELECT COALESCE(SUM(cost_amount), 0) AS cost_amount,
                   COUNT(*) AS requests,
                   COALESCE(SUM(prompt_tokens), 0) AS prompt_tokens,
                   COALESCE(SUM(completion_tokens), 0) AS completion_tokens,
                   COALESCE(SUM(cached_tokens), 0) AS cached_tokens
            FROM usage_records
            WHERE workspace_id = #{workspaceId} AND created_at >= #{from} AND created_at < #{to}
            """)
    CostStatsRow totalByWorkspace(@Param("workspaceId") long workspaceId, @Param("from") Instant from,
            @Param("to") Instant to);

    @Select("""
            SELECT model AS group_name, COUNT(*) AS requests,
                   COALESCE(SUM(prompt_tokens), 0) AS prompt_tokens,
                   COALESCE(SUM(completion_tokens), 0) AS completion_tokens,
                   COALESCE(SUM(cached_tokens), 0) AS cached_tokens,
                   COALESCE(SUM(cost_amount), 0) AS cost_amount
            FROM usage_records
            WHERE workspace_id = #{workspaceId} AND created_at >= #{from} AND created_at < #{to}
            GROUP BY model
            ORDER BY cost_amount DESC, model ASC
            """)
    List<CostStatsRow> byModel(@Param("workspaceId") long workspaceId, @Param("from") Instant from,
            @Param("to") Instant to);

    @Select("""
            SELECT r.agent_profile_id AS group_id, MAX(COALESCE(ap.name, CONCAT('Agent #', COALESCE(r.agent_profile_id, 0)))) AS group_name,
                   COUNT(*) AS requests,
                   COALESCE(SUM(u.prompt_tokens), 0) AS prompt_tokens,
                   COALESCE(SUM(u.completion_tokens), 0) AS completion_tokens,
                   COALESCE(SUM(u.cached_tokens), 0) AS cached_tokens,
                   COALESCE(SUM(u.cost_amount), 0) AS cost_amount
            FROM usage_records u
            JOIN runs r ON r.id = u.run_id
            JOIN sessions s ON s.id = r.session_id
            LEFT JOIN agent_profiles ap ON ap.id = r.agent_profile_id
            WHERE u.workspace_id = #{workspaceId} AND u.created_at >= #{from} AND u.created_at < #{to}
            GROUP BY r.agent_profile_id
            ORDER BY cost_amount DESC
            """)
    List<CostStatsRow> byAgent(@Param("workspaceId") long workspaceId, @Param("from") Instant from,
            @Param("to") Instant to);

    @Select("""
            SELECT COALESCE(r.initiator_user_id, s.user_id) AS group_id,
                   MAX(COALESCE(u2.display_name, u2.username, CONCAT('User #', COALESCE(r.initiator_user_id, s.user_id, 0)))) AS group_name,
                   COUNT(*) AS requests,
                   COALESCE(SUM(u.prompt_tokens), 0) AS prompt_tokens,
                   COALESCE(SUM(u.completion_tokens), 0) AS completion_tokens,
                   COALESCE(SUM(u.cached_tokens), 0) AS cached_tokens,
                   COALESCE(SUM(u.cost_amount), 0) AS cost_amount
            FROM usage_records u
            JOIN runs r ON r.id = u.run_id
            JOIN sessions s ON s.id = r.session_id
            LEFT JOIN users u2 ON u2.id = COALESCE(r.initiator_user_id, s.user_id)
            WHERE u.workspace_id = #{workspaceId} AND u.created_at >= #{from} AND u.created_at < #{to}
            GROUP BY COALESCE(r.initiator_user_id, s.user_id)
            ORDER BY cost_amount DESC
            """)
    List<CostStatsRow> byUser(@Param("workspaceId") long workspaceId, @Param("from") Instant from,
            @Param("to") Instant to);

    @Select("""
            SELECT COALESCE(SUM(cost_amount), 0)
            FROM usage_records
            WHERE workspace_id = #{workspaceId} AND created_at >= #{from} AND created_at < #{to}
            """)
    BigDecimal usedByWorkspace(@Param("workspaceId") long workspaceId, @Param("from") Instant from,
            @Param("to") Instant to);

    @Select("""
            SELECT COALESCE(SUM(u.cost_amount), 0)
            FROM usage_records u
            JOIN runs r ON r.id = u.run_id
            JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId} AND r.agent_profile_id = #{agentProfileId}
              AND u.created_at >= #{from} AND u.created_at < #{to}
            """)
    BigDecimal usedByAgent(@Param("workspaceId") long workspaceId, @Param("agentProfileId") long agentProfileId,
            @Param("from") Instant from, @Param("to") Instant to);

    @Select("""
            SELECT COALESCE(SUM(u.cost_amount), 0)
            FROM usage_records u
            JOIN runs r ON r.id = u.run_id
            JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId} AND COALESCE(r.initiator_user_id, s.user_id) = #{userId}
              AND u.created_at >= #{from} AND u.created_at < #{to}
            """)
    BigDecimal usedByUser(@Param("workspaceId") long workspaceId, @Param("userId") long userId,
            @Param("from") Instant from, @Param("to") Instant to);

    @Select("SELECT COALESCE(display_name, username) FROM users WHERE id = #{userId} LIMIT 1")
    String userName(@Param("userId") long userId);

    @Select("SELECT name FROM agent_profiles WHERE id = #{agentId} AND workspace_id = #{workspaceId} LIMIT 1")
    String agentName(@Param("workspaceId") long workspaceId, @Param("agentId") long agentId);
}
