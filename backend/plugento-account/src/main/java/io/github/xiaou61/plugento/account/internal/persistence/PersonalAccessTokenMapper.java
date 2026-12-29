package io.github.xiaou61.plugento.account.internal.persistence;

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
public interface PersonalAccessTokenMapper {

    String COLS = "id, workspace_id, user_id, name, token_prefix, token_hash, scopes_json, enabled, "
            + "expires_at, last_used_at, created_at";

    @Select("SELECT " + COLS + " FROM personal_access_tokens WHERE token_hash = #{tokenHash}")
    Optional<PersonalAccessTokenRow> findByHash(@Param("tokenHash") String tokenHash);

    @Select("SELECT " + COLS + " FROM personal_access_tokens WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<PersonalAccessTokenRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM personal_access_tokens WHERE workspace_id = #{workspaceId} "
            + "AND user_id = #{userId} ORDER BY id DESC")
    List<PersonalAccessTokenRow> listByUser(@Param("workspaceId") long workspaceId, @Param("userId") long userId);

    @Insert("""
            INSERT INTO personal_access_tokens (workspace_id, user_id, name, token_prefix, token_hash,
                                                scopes_json, enabled, expires_at, created_at)
            VALUES (#{workspaceId}, #{userId}, #{name}, #{tokenPrefix}, #{tokenHash},
                    #{scopesJson}, #{enabled}, #{expiresAt}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(PersonalAccessTokenRow row);

    @Update("UPDATE personal_access_tokens SET last_used_at = #{now} WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int touch(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("now") Instant now);

    @Delete("DELETE FROM personal_access_tokens WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int deleteById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM personal_access_tokens WHERE workspace_id = #{workspaceId} AND user_id = #{userId}")
    int deleteByUser(@Param("workspaceId") long workspaceId, @Param("userId") long userId);
}
