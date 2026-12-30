package io.github.xiaou61.plugento.workflow.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface WorkflowRunMapper {

    String COLUMNS = "id, workspace_id, workflow_id, workflow_name, triggered_by, source_session_id, parent_run_id, "
            + "input_text, status, current_step_index, error_message, created_at, updated_at, finished_at";

    @Insert("""
            INSERT INTO workflow_runs (workspace_id, workflow_id, workflow_name, triggered_by, source_session_id,
                                       parent_run_id, input_text, status, current_step_index, created_at, updated_at)
            VALUES (#{workspaceId}, #{workflowId}, #{workflowName}, #{triggeredBy}, #{sourceSessionId},
                    #{parentRunId}, #{inputText}, #{status}, #{currentStepIndex}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(WorkflowRunRow row);

    @Update("""
            UPDATE workflow_runs SET status = #{status}, current_step_index = #{currentStepIndex},
                   error_message = #{errorMessage}, updated_at = #{updatedAt}, finished_at = #{finishedAt}
            WHERE id = #{id} AND status = #{expectedStatus}
            """)
    int transition(@Param("id") long id, @Param("expectedStatus") String expectedStatus,
            @Param("status") String status,
            @Param("currentStepIndex") int currentStepIndex, @Param("errorMessage") String errorMessage,
            @Param("updatedAt") java.time.Instant updatedAt, @Param("finishedAt") java.time.Instant finishedAt);

    @Update("""
            UPDATE workflow_runs SET status = #{status}, current_step_index = #{currentStepIndex},
                   error_message = #{errorMessage}, updated_at = #{updatedAt}, finished_at = #{finishedAt}
            WHERE id = #{id} AND status IN ('PENDING', 'RUNNING', 'WAITING_APPROVAL')
            """)
    int cancelActive(@Param("id") long id, @Param("status") String status,
            @Param("currentStepIndex") int currentStepIndex, @Param("errorMessage") String errorMessage,
            @Param("updatedAt") java.time.Instant updatedAt, @Param("finishedAt") java.time.Instant finishedAt);

    @Select("SELECT " + COLUMNS + " FROM workflow_runs WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<WorkflowRunRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM workflow_runs WHERE workspace_id = #{workspaceId} "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<WorkflowRunRow> list(@Param("workspaceId") long workspaceId, @Param("offset") long offset,
            @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM workflow_runs WHERE workspace_id = #{workspaceId}")
    long count(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM workflow_runs WHERE workspace_id = #{workspaceId} "
            + "AND workflow_id = #{workflowId} ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<WorkflowRunRow> listByWorkflow(@Param("workspaceId") long workspaceId,
            @Param("workflowId") long workflowId, @Param("offset") long offset, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM workflow_runs WHERE workspace_id = #{workspaceId} AND workflow_id = #{workflowId}")
    long countByWorkflow(@Param("workspaceId") long workspaceId, @Param("workflowId") long workflowId);

    /** 工作区内指定状态的运行（如 WAITING_APPROVAL 供我的待审批过滤）。 */
    @Select("SELECT " + COLUMNS + " FROM workflow_runs WHERE workspace_id = #{workspaceId} "
            + "AND status = #{status} ORDER BY id DESC")
    List<WorkflowRunRow> listByStatus(@Param("workspaceId") long workspaceId, @Param("status") String status);

    /** 全库指定状态的运行（供审批超时自动拒绝的定时扫描）。 */
    @Select("SELECT " + COLUMNS + " FROM workflow_runs WHERE status = #{status} ORDER BY id ASC")
    List<WorkflowRunRow> listAllByStatus(@Param("status") String status);

    /** 长时间未更新的 PENDING / RUNNING 运行（服务重启或执行线程丢失后的回收候选）。 */
    @Select("SELECT " + COLUMNS + " FROM workflow_runs WHERE "
            + "(status = 'PENDING' AND updated_at < #{pendingBefore}) "
            + "OR (status = 'RUNNING' AND updated_at < #{runningBefore})")
    List<WorkflowRunRow> listStale(@Param("pendingBefore") java.time.Instant pendingBefore,
            @Param("runningBefore") java.time.Instant runningBefore);
}
