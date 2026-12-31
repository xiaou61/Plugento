package io.github.xiaou61.plugento.kernel.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentVersionMapper {

    String COLS = "id, workspace_id, agent_profile_id, version_no, snapshot_json, change_note, created_by, created_at";

    @Select("SELECT " + COLS + " FROM agent_profile_versions "
            + "WHERE workspace_id = #{workspaceId} AND agent_profile_id = #{agentId} "
            + "ORDER BY version_no DESC LIMIT #{limit} OFFSET #{offset}")
    List<AgentVersionRow> list(@Param("workspaceId") long workspaceId, @Param("agentId") long agentId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM agent_profile_versions WHERE workspace_id = #{workspaceId} "
            + "AND agent_profile_id = #{agentId}")
    long count(@Param("workspaceId") long workspaceId, @Param("agentId") long agentId);

    @Select("SELECT " + COLS + " FROM agent_profile_versions "
            + "WHERE workspace_id = #{workspaceId} AND agent_profile_id = #{agentId} AND version_no = #{versionNo}")
    Optional<AgentVersionRow> find(@Param("workspaceId") long workspaceId, @Param("agentId") long agentId,
            @Param("versionNo") int versionNo);

    @Select("SELECT COALESCE(MAX(version_no), 0) FROM agent_profile_versions WHERE agent_profile_id = #{agentId}")
    int maxVersionNo(@Param("agentId") long agentId);

    @Delete("DELETE FROM agent_profile_versions WHERE workspace_id = #{workspaceId} AND agent_profile_id = #{agentId}")
    int deleteByAgent(@Param("workspaceId") long workspaceId, @Param("agentId") long agentId);

    @Insert("""
            INSERT INTO agent_profile_versions (workspace_id, agent_profile_id, version_no, snapshot_json,
                                                change_note, created_by, created_at)
            VALUES (#{workspaceId}, #{agentProfileId}, #{versionNo}, #{snapshotJson}, #{changeNote},
                    #{createdBy}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AgentVersionRow row);
}
