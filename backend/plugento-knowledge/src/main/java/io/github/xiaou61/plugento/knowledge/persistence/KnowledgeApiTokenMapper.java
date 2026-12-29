package io.github.xiaou61.plugento.knowledge.persistence;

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
public interface KnowledgeApiTokenMapper {

    String COLS = "id, workspace_id, name, token_prefix, token_hash, kb_keys_json, tools_json, rate_limit_per_minute, "
            + "enabled, expires_at, last_used_at, created_by, created_at";

    @Insert("""
            INSERT INTO knowledge_api_tokens (workspace_id, name, token_prefix, token_hash, kb_keys_json, tools_json,
                                              rate_limit_per_minute, enabled, expires_at, created_by, created_at)
            VALUES (#{workspaceId}, #{name}, #{tokenPrefix}, #{tokenHash}, #{kbKeysJson}, #{toolsJson},
                    #{rateLimitPerMinute}, #{enabled}, #{expiresAt}, #{createdBy}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeApiTokenRow row);

    @Select("SELECT " + COLS + " FROM knowledge_api_tokens WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<KnowledgeApiTokenRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM knowledge_api_tokens WHERE token_hash = #{hash} LIMIT 1")
    Optional<KnowledgeApiTokenRow> findByHash(@Param("hash") String hash);

    @Update("UPDATE knowledge_api_tokens SET last_used_at = #{now} WHERE id = #{id}")
    int touch(@Param("id") long id, @Param("now") Instant now);

    @Delete("DELETE FROM knowledge_api_tokens WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
