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
public interface ScheduledTaskMapper {

    String COLUMNS = "id, workspace_id, session_id, name, cron_expression, prompt, prompt_template_id, prompt_version_no, "
            + "prompt_variables_json, push_channel_type, push_channel_key, push_target, enabled, created_by, "
            + "last_run_at, last_error, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM scheduled_tasks WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<ScheduledTaskRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM scheduled_tasks WHERE enabled = TRUE ORDER BY id ASC")
    List<ScheduledTaskRow> listEnabled();

    @Select("SELECT " + COLUMNS + " FROM scheduled_tasks WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<ScheduledTaskRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM scheduled_tasks WHERE workspace_id = #{workspaceId} "
            + "AND prompt_template_id = #{templateId} ORDER BY id ASC")
    List<ScheduledTaskRow> listByPromptTemplate(@Param("workspaceId") long workspaceId,
            @Param("templateId") long templateId);

    @Insert("""
            INSERT INTO scheduled_tasks (workspace_id, session_id, name, cron_expression, prompt, prompt_template_id,
                                         prompt_version_no, prompt_variables_json, push_channel_type,
                                         push_channel_key, push_target, enabled, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{sessionId}, #{name}, #{cronExpression}, #{prompt}, #{promptTemplateId},
                    #{promptVersionNo}, #{promptVariablesJson}, #{pushChannelType}, #{pushChannelKey}, #{pushTarget},
                    #{enabled}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ScheduledTaskRow row);

    @Update("""
            UPDATE scheduled_tasks SET name = #{name}, session_id = #{sessionId}, cron_expression = #{cronExpression},
                   prompt = #{prompt}, prompt_template_id = #{promptTemplateId},
                   prompt_version_no = #{promptVersionNo}, prompt_variables_json = #{promptVariablesJson},
                   push_channel_type = #{pushChannelType}, push_channel_key = #{pushChannelKey},
                   push_target = #{pushTarget}, enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(ScheduledTaskRow row);

    /** 原子 claim：只有把 last_run_at 从 expected 改成 now 成功的一条（多副本只有一个）才可执行。 */
    @Update(value = """
            UPDATE scheduled_tasks SET last_run_at = #{lastRunAt}, last_error = NULL, updated_at = #{updatedAt}
            WHERE id = #{id} AND enabled = TRUE AND last_run_at <=> #{expectedLastRunAt}
            """, databaseId = "mysql")
    @Update(value = """
            UPDATE scheduled_tasks SET last_run_at = #{lastRunAt}, last_error = NULL, updated_at = #{updatedAt}
            WHERE id = #{id} AND enabled = TRUE
              AND last_run_at IS NOT DISTINCT FROM CAST(#{expectedLastRunAt} AS TIMESTAMP)
            """, databaseId = "postgres")
    int claimRun(@Param("id") long id, @Param("expectedLastRunAt") Instant expectedLastRunAt,
            @Param("lastRunAt") Instant lastRunAt, @Param("updatedAt") Instant updatedAt);

    @Update("UPDATE scheduled_tasks SET last_error = #{lastError}, updated_at = #{updatedAt} WHERE id = #{id}")
    int setLastError(@Param("id") long id, @Param("lastError") String lastError,
            @Param("updatedAt") Instant updatedAt);

    /** 异步 Run 到终态后回写：last_run_at 用完成时间，last_error 取错误信息（成功为 null）。 */
    @Update("""
            UPDATE scheduled_tasks SET last_run_at = #{lastRunAt}, last_error = #{lastError}, updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int setResult(@Param("id") long id, @Param("lastRunAt") Instant lastRunAt,
            @Param("lastError") String lastError, @Param("updatedAt") Instant updatedAt);

    /** 会话已被删除时停用任务，避免调度器永久重试。 */
    @Update("UPDATE scheduled_tasks SET enabled = FALSE, last_error = #{lastError}, updated_at = #{updatedAt} WHERE id = #{id}")
    int disable(@Param("id") long id, @Param("lastError") String lastError, @Param("updatedAt") Instant updatedAt);

    @Delete("DELETE FROM scheduled_tasks WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
