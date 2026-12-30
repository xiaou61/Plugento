package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentTokenQuotaMapper {

    String COLUMNS = "id, workspace_id, agent_profile_id, scope, user_id, window_type, limit_m, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM agent_token_quotas "
            + "WHERE workspace_id = #{workspaceId} AND agent_profile_id = #{agentProfileId} "
            + "ORDER BY scope ASC, user_id ASC, window_type ASC")
    List<AgentTokenQuotaRow> listByAgent(@Param("workspaceId") long workspaceId,
            @Param("agentProfileId") long agentProfileId);

    @Select("SELECT " + COLUMNS + " FROM agent_token_quotas WHERE workspace_id = #{workspaceId} "
            + "ORDER BY agent_profile_id ASC, scope ASC, user_id ASC, window_type ASC")
    List<AgentTokenQuotaRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM agent_token_quotas WHERE workspace_id = #{workspaceId} "
            + "AND agent_profile_id = #{agentProfileId} AND scope = 'USER' AND user_id > 0 "
            + "ORDER BY user_id ASC, window_type ASC")
    List<AgentTokenQuotaRow> listUserOverrides(@Param("workspaceId") long workspaceId,
            @Param("agentProfileId") long agentProfileId);

    @Insert(value = """
            INSERT INTO agent_token_quotas (workspace_id, agent_profile_id, scope, user_id, window_type,
                                            limit_m, created_at, updated_at)
            VALUES (#{workspaceId}, #{agentProfileId}, #{scope}, #{userId}, #{windowType},
                    #{limitM}, #{createdAt}, #{updatedAt})
            ON DUPLICATE KEY UPDATE limit_m = #{limitM}, updated_at = #{updatedAt}
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO agent_token_quotas (workspace_id, agent_profile_id, scope, user_id, window_type,
                                            limit_m, created_at, updated_at)
            VALUES (#{workspaceId}, #{agentProfileId}, #{scope}, #{userId}, #{windowType},
                    #{limitM}, #{createdAt}, #{updatedAt})
            ON CONFLICT (workspace_id, agent_profile_id, scope, user_id, window_type)
            DO UPDATE SET limit_m = EXCLUDED.limit_m, updated_at = EXCLUDED.updated_at
            """, databaseId = "postgres")
    int upsert(AgentTokenQuotaRow row);

    @Delete("DELETE FROM agent_token_quotas WHERE workspace_id = #{workspaceId} "
            + "AND agent_profile_id = #{agentProfileId} AND scope = #{scope} AND user_id = #{userId}")
    int deleteByScopeUser(@Param("workspaceId") long workspaceId, @Param("agentProfileId") long agentProfileId,
            @Param("scope") String scope, @Param("userId") long userId);

    @Delete("DELETE FROM agent_token_quotas WHERE workspace_id = #{workspaceId} "
            + "AND agent_profile_id = #{agentProfileId}")
    int deleteByAgent(@Param("workspaceId") long workspaceId, @Param("agentProfileId") long agentProfileId);
}
