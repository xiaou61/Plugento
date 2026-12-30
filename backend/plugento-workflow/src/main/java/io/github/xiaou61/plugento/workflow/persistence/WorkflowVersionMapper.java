package io.github.xiaou61.plugento.workflow.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkflowVersionMapper {

    String COLS = "id, workspace_id, workflow_id, version_no, name, description, steps_json, enabled, created_by, "
            + "created_at";

    @Insert("""
            INSERT INTO workflow_definition_versions (workspace_id, workflow_id, version_no, name, description,
                                                      steps_json, enabled, created_by, created_at)
            VALUES (#{workspaceId}, #{workflowId}, #{versionNo}, #{name}, #{description}, #{stepsJson}, #{enabled},
                    #{createdBy}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(WorkflowVersionRow row);

    @Select("SELECT " + COLS + " FROM workflow_definition_versions WHERE workspace_id = #{workspaceId} "
            + "AND workflow_id = #{workflowId} ORDER BY version_no DESC LIMIT #{limit} OFFSET #{offset}")
    List<WorkflowVersionRow> list(@Param("workspaceId") long workspaceId, @Param("workflowId") long workflowId,
            @Param("offset") long offset, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM workflow_definition_versions WHERE workspace_id = #{workspaceId} "
            + "AND workflow_id = #{workflowId}")
    long count(@Param("workspaceId") long workspaceId, @Param("workflowId") long workflowId);

    @Select("SELECT " + COLS + " FROM workflow_definition_versions WHERE workspace_id = #{workspaceId} "
            + "AND workflow_id = #{workflowId} AND version_no = #{versionNo}")
    Optional<WorkflowVersionRow> find(@Param("workspaceId") long workspaceId, @Param("workflowId") long workflowId,
            @Param("versionNo") int versionNo);

    @Select("SELECT MAX(version_no) FROM workflow_definition_versions WHERE workspace_id = #{workspaceId} "
            + "AND workflow_id = #{workflowId}")
    Integer maxVersionNo(@Param("workspaceId") long workspaceId, @Param("workflowId") long workflowId);

    @Delete("DELETE FROM workflow_definition_versions WHERE workspace_id = #{workspaceId} "
            + "AND workflow_id = #{workflowId}")
    int deleteByWorkflow(@Param("workspaceId") long workspaceId, @Param("workflowId") long workflowId);
}
