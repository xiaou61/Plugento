package io.github.xiaou61.plugento.a2a.persistence;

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
public interface A2aTaskMapper {

    String COLUMNS = "id, workspace_id, task_id, context_id, message_id, target_type, target_id, session_id, run_id, "
            + "workflow_run_id, status, input_text, output_text, error_message, created_by, created_at, updated_at";

    String TERMINAL_STATES = "('TASK_STATE_COMPLETED','TASK_STATE_FAILED','TASK_STATE_CANCELED','TASK_STATE_REJECTED')";

    @Insert("""
            INSERT INTO a2a_tasks (workspace_id, task_id, context_id, message_id, target_type, target_id,
                                   session_id, run_id, workflow_run_id, status, input_text, output_text,
                                   error_message, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{taskId}, #{contextId}, #{messageId}, #{targetType}, #{targetId},
                    #{sessionId}, #{runId}, #{workflowRunId}, #{status}, #{inputText}, #{outputText},
                    #{errorMessage}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(A2aTaskRow row);

    @Update("""
            UPDATE a2a_tasks SET session_id = #{sessionId}, run_id = #{runId}, workflow_run_id = #{workflowRunId},
                   status = #{status}, output_text = #{outputText}, error_message = #{errorMessage},
                   updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int update(A2aTaskRow row);

    @Delete("DELETE FROM a2a_tasks WHERE id = #{id}")
    int deleteById(@Param("id") long id);

    @Select("SELECT " + COLUMNS + " FROM a2a_tasks WHERE workspace_id = #{workspaceId} AND task_id = #{taskId}")
    Optional<A2aTaskRow> findByTaskId(@Param("workspaceId") long workspaceId, @Param("taskId") String taskId);

    @Select("SELECT " + COLUMNS + " FROM a2a_tasks WHERE workspace_id = #{workspaceId} "
            + "AND message_id = #{messageId} ORDER BY id ASC LIMIT 1")
    Optional<A2aTaskRow> findByMessageId(@Param("workspaceId") long workspaceId,
            @Param("messageId") String messageId);

    @Select("SELECT " + COLUMNS + " FROM a2a_tasks WHERE workspace_id = #{workspaceId} "
            + "AND created_by = #{createdBy} AND context_id = #{contextId} ORDER BY id DESC LIMIT 1")
    Optional<A2aTaskRow> findLatestByContext(@Param("workspaceId") long workspaceId,
            @Param("createdBy") long createdBy, @Param("contextId") String contextId);

    @Select("SELECT " + COLUMNS + " FROM a2a_tasks WHERE workspace_id = #{workspaceId} "
            + "AND created_by = #{createdBy} AND status NOT IN " + TERMINAL_STATES + " ORDER BY id ASC")
    List<A2aTaskRow> listNonTerminalByUser(@Param("workspaceId") long workspaceId,
            @Param("createdBy") long createdBy);

    @Select("""
            <script>
            SELECT id, workspace_id, task_id, context_id, message_id, target_type, target_id, session_id, run_id,
                   workflow_run_id, status, input_text, output_text, error_message, created_by, created_at, updated_at
            FROM a2a_tasks
            WHERE workspace_id = #{workspaceId} AND created_by = #{createdBy}
            <if test="contextId != null"> AND context_id = #{contextId}</if>
            <if test="status != null"> AND status = #{status}</if>
            <if test="updatedAfter != null"> AND updated_at &gt;= #{updatedAfter}</if>
            <if test="cursorUpdatedAt != null">
              AND (updated_at &lt; #{cursorUpdatedAt} OR (updated_at = #{cursorUpdatedAt} AND id &lt; #{cursorId}))
            </if>
            ORDER BY updated_at DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<A2aTaskRow> listForUser(@Param("workspaceId") long workspaceId, @Param("createdBy") long createdBy,
            @Param("contextId") String contextId, @Param("status") String status,
            @Param("updatedAfter") Instant updatedAfter, @Param("cursorUpdatedAt") Instant cursorUpdatedAt,
            @Param("cursorId") Long cursorId, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT COUNT(*) FROM a2a_tasks
            WHERE workspace_id = #{workspaceId} AND created_by = #{createdBy}
            <if test="contextId != null"> AND context_id = #{contextId}</if>
            <if test="status != null"> AND status = #{status}</if>
            <if test="updatedAfter != null"> AND updated_at &gt;= #{updatedAfter}</if>
            </script>
            """)
    long countForUser(@Param("workspaceId") long workspaceId, @Param("createdBy") long createdBy,
            @Param("contextId") String contextId, @Param("status") String status,
            @Param("updatedAfter") Instant updatedAfter);

    @Select("SELECT " + COLUMNS + " FROM a2a_tasks WHERE workspace_id = #{workspaceId} "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<A2aTaskRow> listPage(@Param("workspaceId") long workspaceId, @Param("offset") long offset,
            @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM a2a_tasks WHERE workspace_id = #{workspaceId}")
    long count(@Param("workspaceId") long workspaceId);
}
