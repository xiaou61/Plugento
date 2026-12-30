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
public interface OAuthClientMapper {

    String COLS = "id, workspace_id, name, client_id, secret_prefix, secret_hash, scopes_json, enabled, "
            + "created_by, last_used_at, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM oauth_clients WHERE client_id = #{clientId}")
    Optional<OAuthClientRow> findByClientId(@Param("clientId") String clientId);

    @Select("SELECT " + COLS + " FROM oauth_clients WHERE id = #{id}")
    Optional<OAuthClientRow> findById(@Param("id") long id);

    @Select("SELECT " + COLS + " FROM oauth_clients WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<OAuthClientRow> findInWorkspace(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM oauth_clients WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<OAuthClientRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO oauth_clients (workspace_id, name, client_id, secret_prefix, secret_hash, scopes_json,
                                       enabled, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{clientId}, #{secretPrefix}, #{secretHash}, #{scopesJson},
                    #{enabled}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OAuthClientRow row);

    @Update("""
            UPDATE oauth_clients SET name = #{name}, scopes_json = #{scopesJson}, enabled = #{enabled},
                   updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(OAuthClientRow row);

    @Update("UPDATE oauth_clients SET last_used_at = #{now} WHERE id = #{id}")
    int touchLastUsed(@Param("id") long id, @Param("now") Instant now);

    @Delete("DELETE FROM oauth_clients WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int deleteById(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
