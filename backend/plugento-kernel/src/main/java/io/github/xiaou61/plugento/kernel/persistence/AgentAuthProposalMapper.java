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
public interface AgentAuthProposalMapper {

    String COLS = "id, workspace_id, run_id, session_id, step_id, agent_profile_id, user_id, tool_name, "
            + "operation_summary, arguments_hash, arguments_summary, status, delegation_json, token_hash, "
            + "token_prefix, token_expires_at, decided_by, decided_at, consumed_at, expires_at, created_at";

    @Insert("""
            INSERT INTO agent_auth_proposals (workspace_id, run_id, session_id, step_id, agent_profile_id, user_id,
                                              tool_name, operation_summary, arguments_hash, arguments_summary,
                                              status, delegation_json, expires_at, created_at)
            VALUES (#{workspaceId}, #{runId}, #{sessionId}, #{stepId}, #{agentProfileId}, #{userId},
                    #{toolName}, #{operationSummary}, #{argumentsHash}, #{argumentsSummary},
                    #{status}, #{delegationJson}, #{expiresAt}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AgentAuthProposalRow row);

    @Select("SELECT " + COLS + " FROM agent_auth_proposals WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<AgentAuthProposalRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM agent_auth_proposals WHERE run_id = #{runId} AND step_id = #{stepId} "
            + "AND status = 'PENDING' ORDER BY id DESC LIMIT 1")
    Optional<AgentAuthProposalRow> findPendingByRunStep(@Param("runId") long runId, @Param("stepId") long stepId);

    @Select("SELECT " + COLS + " FROM agent_auth_proposals WHERE workspace_id = #{workspaceId} "
            + "AND run_id = #{runId} ORDER BY id ASC")
    List<AgentAuthProposalRow> listByRun(@Param("workspaceId") long workspaceId, @Param("runId") long runId);

    @Select("<script>SELECT COUNT(*) FROM agent_auth_proposals WHERE workspace_id = #{workspaceId}"
            + "<if test='status != null'> AND status = #{status}</if>"
            + "<if test='runId != null'> AND run_id = #{runId}</if></script>")
    long countFiltered(@Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("runId") Long runId);

    @Select("<script>SELECT " + COLS + " FROM agent_auth_proposals WHERE workspace_id = #{workspaceId}"
            + "<if test='status != null'> AND status = #{status}</if>"
            + "<if test='runId != null'> AND run_id = #{runId}</if>"
            + " ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<AgentAuthProposalRow> listFiltered(@Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("runId") Long runId, @Param("limit") int limit, @Param("offset") long offset);

    @Update("""
            UPDATE agent_auth_proposals SET status = #{status}, decided_by = #{decidedBy}, decided_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND status = 'PENDING'
            """)
    int markDecided(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("decidedBy") Long decidedBy, @Param("now") Instant now);

    @Update("""
            UPDATE agent_auth_proposals SET status = 'EXPIRED'
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND status = 'PENDING'
            """)
    int markExpired(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Update("""
            UPDATE agent_auth_proposals SET status = 'CANCELLED', decided_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND status = 'PENDING'
            """)
    int markCancelled(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("now") Instant now);

    @Update("""
            UPDATE agent_auth_proposals SET token_hash = #{tokenHash}, token_prefix = #{tokenPrefix},
                   token_expires_at = #{tokenExpiresAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND status = 'APPROVED'
              AND consumed_at IS NULL AND token_hash IS NULL
            """)
    int setToken(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("tokenHash") String tokenHash, @Param("tokenPrefix") String tokenPrefix,
            @Param("tokenExpiresAt") Instant tokenExpiresAt);

    @Update("""
            UPDATE agent_auth_proposals SET status = 'CONSUMED', consumed_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND status = 'APPROVED'
              AND token_hash = #{tokenHash} AND consumed_at IS NULL AND token_expires_at >= #{now}
            """)
    int consume(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("tokenHash") String tokenHash, @Param("now") Instant now);
}
