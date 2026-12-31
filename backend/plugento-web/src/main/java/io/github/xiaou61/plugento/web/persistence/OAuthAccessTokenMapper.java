package io.github.xiaou61.plugento.web.persistence;

import java.time.Instant;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface OAuthAccessTokenMapper {

    String COLS = "id, client_id, workspace_id, token_prefix, token_hash, scopes_json, delegation_json, expires_at, "
            + "revoked_at, last_used_at, created_at";

    @Select("SELECT " + COLS + " FROM oauth_access_tokens WHERE token_hash = #{tokenHash}")
    Optional<OAuthAccessTokenRow> findByHash(@Param("tokenHash") String tokenHash);

    @Insert("""
            INSERT INTO oauth_access_tokens (client_id, workspace_id, token_prefix, token_hash, scopes_json,
                                             delegation_json, expires_at, created_at)
            VALUES (#{clientId}, #{workspaceId}, #{tokenPrefix}, #{tokenHash}, #{scopesJson},
                    #{delegationJson}, #{expiresAt}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OAuthAccessTokenRow row);

    @Update("UPDATE oauth_access_tokens SET last_used_at = #{now} WHERE id = #{id}")
    int touch(@Param("id") long id, @Param("now") Instant now);

    @Update("""
            UPDATE oauth_access_tokens SET revoked_at = #{now}
            WHERE client_id = #{clientId} AND revoked_at IS NULL
            """)
    int revokeByClientId(@Param("clientId") long clientId, @Param("now") Instant now);

    @Delete("DELETE FROM oauth_access_tokens WHERE client_id = #{clientId}")
    int deleteByClientId(@Param("clientId") long clientId);
}
