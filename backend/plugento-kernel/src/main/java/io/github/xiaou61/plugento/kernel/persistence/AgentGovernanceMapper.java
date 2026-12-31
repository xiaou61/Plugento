package io.github.xiaou61.plugento.kernel.persistence;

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
public interface AgentGovernanceMapper {

    String COLS = "id, workspace_id, agent_profile_id, owner_user_id, risk_level, autonomy_level, review_cycle_days, "
            + "last_reviewed_at, last_reviewed_by, review_note, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM agent_governance_profiles "
            + "WHERE workspace_id = #{workspaceId} AND agent_profile_id = #{agentId}")
    Optional<AgentGovernanceRow> findByAgent(@Param("workspaceId") long workspaceId,
            @Param("agentId") long agentId);

    @Select("SELECT " + COLS + " FROM agent_governance_profiles WHERE workspace_id = #{workspaceId} "
            + "ORDER BY agent_profile_id ASC")
    List<AgentGovernanceRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO agent_governance_profiles (workspace_id, agent_profile_id, owner_user_id, risk_level,
                                                   autonomy_level, review_cycle_days, last_reviewed_at,
                                                   last_reviewed_by, review_note, created_at, updated_at)
            VALUES (#{workspaceId}, #{agentProfileId}, #{ownerUserId}, #{riskLevel}, #{autonomyLevel},
                    #{reviewCycleDays}, #{lastReviewedAt}, #{lastReviewedBy}, #{reviewNote}, #{createdAt},
                    #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AgentGovernanceRow row);

    @Update("""
            UPDATE agent_governance_profiles SET owner_user_id = #{ownerUserId}, risk_level = #{riskLevel},
                   autonomy_level = #{autonomyLevel}, review_cycle_days = #{reviewCycleDays},
                   last_reviewed_at = #{lastReviewedAt}, last_reviewed_by = #{lastReviewedBy},
                   review_note = #{reviewNote}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(AgentGovernanceRow row);

    @Delete("DELETE FROM agent_governance_profiles WHERE workspace_id = #{workspaceId} "
            + "AND agent_profile_id = #{agentId}")
    int deleteByAgent(@Param("workspaceId") long workspaceId, @Param("agentId") long agentId);
}
