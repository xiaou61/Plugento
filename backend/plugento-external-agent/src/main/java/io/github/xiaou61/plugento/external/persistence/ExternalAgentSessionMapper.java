package io.github.xiaou61.plugento.external.persistence;

import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ExternalAgentSessionMapper {

    String COLUMNS = "session_id, workspace_id, runtime_key, acp_session_id, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM external_agent_sessions "
            + "WHERE session_id = #{sessionId} AND workspace_id = #{workspaceId}")
    Optional<ExternalAgentSessionRow> find(@Param("sessionId") long sessionId,
            @Param("workspaceId") long workspaceId);

    @Insert(value = """
            INSERT INTO external_agent_sessions (session_id, workspace_id, runtime_key, acp_session_id,
                                                 created_at, updated_at)
            VALUES (#{sessionId}, #{workspaceId}, #{runtimeKey}, #{acpSessionId}, #{createdAt}, #{updatedAt})
            ON DUPLICATE KEY UPDATE workspace_id = VALUES(workspace_id), runtime_key = VALUES(runtime_key),
                acp_session_id = VALUES(acp_session_id), updated_at = VALUES(updated_at)
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO external_agent_sessions (session_id, workspace_id, runtime_key, acp_session_id,
                                                 created_at, updated_at)
            VALUES (#{sessionId}, #{workspaceId}, #{runtimeKey}, #{acpSessionId}, #{createdAt}, #{updatedAt})
            ON CONFLICT (session_id) DO UPDATE SET workspace_id = EXCLUDED.workspace_id,
                runtime_key = EXCLUDED.runtime_key, acp_session_id = EXCLUDED.acp_session_id,
                updated_at = EXCLUDED.updated_at
            """, databaseId = "postgres")
    int upsert(ExternalAgentSessionRow row);

    @Delete("DELETE FROM external_agent_sessions WHERE session_id = #{sessionId} AND workspace_id = #{workspaceId}")
    int delete(@Param("sessionId") long sessionId, @Param("workspaceId") long workspaceId);
}
