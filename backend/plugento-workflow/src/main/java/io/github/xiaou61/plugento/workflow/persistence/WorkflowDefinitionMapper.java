package io.github.xiaou61.plugento.workflow.persistence;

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
public interface WorkflowDefinitionMapper {

    String COLUMNS = "id, workspace_id, name, description, steps_json, enabled, created_by, created_at, updated_at";

    @Insert("""
            INSERT INTO workflow_definitions (workspace_id, name, description, steps_json, enabled, created_by,
                                              created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{description}, #{stepsJson}, #{enabled}, #{createdBy},
                    #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(WorkflowDefinitionRow row);

    @Update("""
            UPDATE workflow_definitions SET name = #{name}, description = #{description}, steps_json = #{stepsJson},
                   enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(WorkflowDefinitionRow row);

    @Delete("DELETE FROM workflow_definitions WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM workflow_definitions WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<WorkflowDefinitionRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM workflow_definitions WHERE workspace_id = #{workspaceId} "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<WorkflowDefinitionRow> list(@Param("workspaceId") long workspaceId, @Param("offset") long offset,
            @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM workflow_definitions WHERE workspace_id = #{workspaceId}")
    long count(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM workflow_definitions WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<WorkflowDefinitionRow> listAllByWorkspace(@Param("workspaceId") long workspaceId);
}
