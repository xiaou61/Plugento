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
public interface AgentGovernanceChangeMapper {

    String COLS = "id, workspace_id, agent_profile_id, workflow_id, workflow_run_id, status, proposed_json, note, "
            + "created_by, created_at, updated_at, resolved_at, resolved_by";

    @Select("SELECT " + COLS + " FROM agent_governance_change_requests "
            + "WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<AgentGovernanceChangeRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("""
            <script>
            SELECT
            """ + COLS + """
            FROM agent_governance_change_requests
            WHERE workspace_id = #{workspaceId}
            <if test="agentId != null">AND agent_profile_id = #{agentId}</if>
            <if test="status != null and status != ''">AND status = #{status}</if>
            ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AgentGovernanceChangeRow> list(@Param("workspaceId") long workspaceId, @Param("agentId") Long agentId,
            @Param("status") String status, @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM agent_governance_change_requests
            WHERE workspace_id = #{workspaceId}
            <if test="agentId != null">AND agent_profile_id = #{agentId}</if>
            <if test="status != null and status != ''">AND status = #{status}</if>
            </script>
            """)
    long count(@Param("workspaceId") long workspaceId, @Param("agentId") Long agentId,
            @Param("status") String status);

    @Select("SELECT COUNT(*) FROM agent_governance_change_requests WHERE workspace_id = #{workspaceId} "
            + "AND status = #{status}")
    long countByStatus(@Param("workspaceId") long workspaceId, @Param("status") String status);

    @Insert("""
            INSERT INTO agent_governance_change_requests (workspace_id, agent_profile_id, workflow_id, workflow_run_id,
                                                          status, proposed_json, note, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{agentProfileId}, #{workflowId}, #{workflowRunId},
                    #{status}, #{proposedJson}, #{note}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AgentGovernanceChangeRow row);

    @Update("""
            UPDATE agent_governance_change_requests SET status = #{status}, resolved_at = #{resolvedAt},
                   resolved_by = #{resolvedBy}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND status = 'PENDING'
            """)
    int resolve(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("resolvedAt") Instant resolvedAt, @Param("resolvedBy") Long resolvedBy,
            @Param("updatedAt") Instant updatedAt);

    @Delete("DELETE FROM agent_governance_change_requests WHERE workspace_id = #{workspaceId} "
            + "AND agent_profile_id = #{agentId}")
    int deleteByAgent(@Param("workspaceId") long workspaceId, @Param("agentId") long agentId);
}
