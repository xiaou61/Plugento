package io.github.xiaou61.plugento.org.persistence;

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
public interface OrgScimTokenMapper {

    String COLS = "id, workspace_id, name, token_hash, token_prefix, enabled, created_by, created_at, last_used_at";

    @Select("SELECT " + COLS + " FROM org_scim_tokens WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<OrgScimTokenRow> list(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM org_scim_tokens WHERE token_hash = #{tokenHash}")
    Optional<OrgScimTokenRow> findByHash(@Param("tokenHash") String tokenHash);

    @Insert("""
            INSERT INTO org_scim_tokens (workspace_id, name, token_hash, token_prefix, enabled, created_by, created_at)
            VALUES (#{workspaceId}, #{name}, #{tokenHash}, #{tokenPrefix}, #{enabled}, #{createdBy}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OrgScimTokenRow row);

    @Delete("DELETE FROM org_scim_tokens WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Update("UPDATE org_scim_tokens SET last_used_at = #{lastUsedAt} WHERE id = #{id}")
    int touch(@Param("id") long id, @Param("lastUsedAt") java.time.Instant lastUsedAt);
}
