package io.github.xiaou61.plugento.observability.performance;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 性能可观测聚合查询（ADR-0094）：业务库 runs/usage_records 窗口样本（上限 2000 条，Java 计算分位数）。 */
@Mapper
public interface PerformanceMapper {

    @Select("""
            SELECT r.id, r.agent_profile_id, r.status, r.started_at, r.finished_at,
                   r.prompt_tokens, r.completion_tokens
            FROM runs r JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId} AND r.started_at >= #{since}
            ORDER BY r.id DESC LIMIT #{limit}
            """)
    List<PerfRunRow> listRuns(@Param("workspaceId") long workspaceId, @Param("since") Instant since,
            @Param("limit") int limit);

    @Select("""
            SELECT u.model, r.agent_profile_id, u.prompt_tokens, u.completion_tokens, u.cached_tokens,
                   u.latency_ms, u.ttft_ms, u.created_at
            FROM usage_records u
            LEFT JOIN runs r ON r.id = u.run_id
            WHERE u.workspace_id = #{workspaceId} AND u.created_at >= #{since}
            ORDER BY u.id DESC LIMIT #{limit}
            """)
    List<PerfUsageRow> listUsage(@Param("workspaceId") long workspaceId, @Param("since") Instant since,
            @Param("limit") int limit);
}
