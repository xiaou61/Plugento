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
public interface AgentAuthPolicyMapper {

    String COLS = "id, workspace_id, name, tool_pattern, agent_profile_id, enabled, created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM agent_auth_policies WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<AgentAuthPolicyRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM agent_auth_policies WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<AgentAuthPolicyRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO agent_auth_policies (workspace_id, name, tool_pattern, agent_profile_id, enabled, created_by,
                                             created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{toolPattern}, #{agentProfileId}, #{enabled}, #{createdBy},
                    #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AgentAuthPolicyRow row);

    @Update("""
            UPDATE agent_auth_policies SET name = #{name}, tool_pattern = #{toolPattern},
                   agent_profile_id = #{agentProfileId}, enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(AgentAuthPolicyRow row);

    @Delete("DELETE FROM agent_auth_policies WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
