package io.github.xiaou61.plugento.web.persistence;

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
public interface AppApiKeyMapper {

    String COLS = "id, workspace_id, name, key_prefix, key_hash, agent_profile_id, scopes_json, enabled, "
            + "expires_at, last_used_at, created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM app_api_keys WHERE key_hash = #{keyHash}")
    Optional<AppApiKeyRow> findByHash(@Param("keyHash") String keyHash);

    @Select("SELECT " + COLS + " FROM app_api_keys WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<AppApiKeyRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM app_api_keys WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<AppApiKeyRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO app_api_keys (workspace_id, name, key_prefix, key_hash, agent_profile_id, scopes_json,
                                      enabled, expires_at, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{keyPrefix}, #{keyHash}, #{agentProfileId}, #{scopesJson},
                    #{enabled}, #{expiresAt}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AppApiKeyRow row);

    @Update("""
            UPDATE app_api_keys SET name = #{name}, agent_profile_id = #{agentProfileId}, scopes_json = #{scopesJson},
                   enabled = #{enabled}, expires_at = #{expiresAt}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(AppApiKeyRow row);

    @Update("UPDATE app_api_keys SET last_used_at = #{now} WHERE id = #{id}")
    int touch(@Param("id") long id, @Param("now") Instant now);

    @Delete("DELETE FROM app_api_keys WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int deleteById(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
