package io.github.xiaou61.plugento.account.internal.persistence;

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
public interface SsoProviderMapper {

    @Select("""
            SELECT id, workspace_id, provider_key, kind, name, enabled, config_json, secret_enc,
                   created_by, created_at, updated_at
            FROM sso_providers WHERE workspace_id = #{workspaceId} ORDER BY id ASC
            """)
    List<SsoProviderRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("""
            SELECT id, workspace_id, provider_key, kind, name, enabled, config_json, secret_enc,
                   created_by, created_at, updated_at
            FROM sso_providers WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    Optional<SsoProviderRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("""
            SELECT id, workspace_id, provider_key, kind, name, enabled, config_json, secret_enc,
                   created_by, created_at, updated_at
            FROM sso_providers WHERE provider_key = #{providerKey}
            """)
    Optional<SsoProviderRow> findByKey(@Param("providerKey") String providerKey);

    @Select("""
            SELECT id, workspace_id, provider_key, kind, name, enabled, config_json, secret_enc,
                   created_by, created_at, updated_at
            FROM sso_providers WHERE enabled = TRUE ORDER BY id ASC
            """)
    List<SsoProviderRow> listEnabled();

    @Insert("""
            INSERT INTO sso_providers (workspace_id, provider_key, kind, name, enabled, config_json,
                                       secret_enc, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{providerKey}, #{kind}, #{name}, #{enabled}, #{configJson},
                    #{secretEnc}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SsoProviderRow row);

    @Update("""
            UPDATE sso_providers SET name = #{name}, enabled = #{enabled}, config_json = #{configJson},
                   secret_enc = #{secretEnc}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(SsoProviderRow row);

    @Delete("DELETE FROM sso_providers WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
