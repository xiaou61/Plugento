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
public interface WebhookTriggerMapper {

    String COLUMNS = "id, workspace_id, name, token_hash, token_prefix, session_id, prompt, prompt_template_id, "
            + "prompt_version_no, prompt_variables_json, rate_limit_per_minute, enabled, created_by, "
            + "last_triggered_at, last_error, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM webhook_triggers WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<WebhookTriggerRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM webhook_triggers WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<WebhookTriggerRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM webhook_triggers WHERE workspace_id = #{workspaceId} "
            + "AND prompt_template_id = #{templateId} ORDER BY id ASC")
    List<WebhookTriggerRow> listByPromptTemplate(@Param("workspaceId") long workspaceId,
            @Param("templateId") long templateId);

    @Select("SELECT " + COLUMNS + " FROM webhook_triggers WHERE token_hash = #{tokenHash}")
    Optional<WebhookTriggerRow> findByTokenHash(@Param("tokenHash") String tokenHash);

    @Insert("""
            INSERT INTO webhook_triggers (workspace_id, name, token_hash, token_prefix, session_id, prompt,
                                          prompt_template_id, prompt_version_no, prompt_variables_json,
                                          rate_limit_per_minute, enabled, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{tokenHash}, #{tokenPrefix}, #{sessionId}, #{prompt},
                    #{promptTemplateId}, #{promptVersionNo}, #{promptVariablesJson},
                    #{rateLimitPerMinute}, #{enabled}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(WebhookTriggerRow row);

    @Update("""
            UPDATE webhook_triggers SET name = #{name}, session_id = #{sessionId}, prompt = #{prompt},
                   prompt_template_id = #{promptTemplateId}, prompt_version_no = #{promptVersionNo},
                   prompt_variables_json = #{promptVariablesJson},
                   rate_limit_per_minute = #{rateLimitPerMinute}, enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(WebhookTriggerRow row);

    @Update("""
            UPDATE webhook_triggers SET last_triggered_at = #{lastTriggeredAt}, last_error = #{lastError},
                   updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int markTriggered(@Param("id") long id, @Param("lastTriggeredAt") Instant lastTriggeredAt,
            @Param("lastError") String lastError, @Param("updatedAt") Instant updatedAt);

    @Delete("DELETE FROM webhook_triggers WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
