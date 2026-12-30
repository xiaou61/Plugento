package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ExtensionConfigMapper {

    @Select("""
            SELECT id, installation_id, config_key, value_enc, is_secret, updated_at
            FROM extension_configs WHERE installation_id = #{installationId} ORDER BY config_key ASC
            """)
    List<ExtensionConfigRow> listByInstallation(@Param("installationId") long installationId);

    @Select("""
            SELECT c.id, c.installation_id, c.config_key, c.value_enc, c.is_secret, c.updated_at
            FROM extension_configs c
            JOIN extension_installations i ON i.id = c.installation_id
            WHERE i.extension_id = #{extensionId} AND i.enabled = TRUE
            ORDER BY c.updated_at DESC, c.id DESC
            """)
    List<ExtensionConfigRow> listByExtensionId(@Param("extensionId") String extensionId);

    @Select("""
            SELECT c.id, c.installation_id, c.config_key, c.value_enc, c.is_secret, c.updated_at
            FROM extension_configs c
            JOIN extension_installations i ON i.id = c.installation_id
            WHERE i.workspace_id = #{workspaceId} AND i.extension_id = #{extensionId}
            ORDER BY c.config_key ASC
            """)
    List<ExtensionConfigRow> listByWorkspaceAndExtension(@Param("workspaceId") long workspaceId,
            @Param("extensionId") String extensionId);

    @Select("""
            SELECT 0 AS id, 0 AS installation_id, config_key, value_enc, is_secret, updated_at
            FROM extension_global_configs WHERE extension_id = #{extensionId} ORDER BY config_key ASC
            """)
    List<ExtensionConfigRow> listByExtensionGlobal(@Param("extensionId") String extensionId);

    @Insert(value = """
            INSERT INTO extension_configs (installation_id, config_key, value_enc, is_secret, updated_at)
            VALUES (#{installationId}, #{configKey}, #{valueEnc}, #{isSecret}, #{updatedAt})
            ON DUPLICATE KEY UPDATE value_enc = VALUES(value_enc), is_secret = VALUES(is_secret),
                                    updated_at = VALUES(updated_at)
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO extension_configs (installation_id, config_key, value_enc, is_secret, updated_at)
            VALUES (#{installationId}, #{configKey}, #{valueEnc}, #{isSecret}, #{updatedAt})
            ON CONFLICT (installation_id, config_key) DO UPDATE SET value_enc = EXCLUDED.value_enc,
                                    is_secret = EXCLUDED.is_secret, updated_at = EXCLUDED.updated_at
            """, databaseId = "postgres")
    int upsert(ExtensionConfigRow row);

    @Insert(value = """
            INSERT INTO extension_global_configs (extension_id, config_key, value_enc, is_secret, updated_at)
            VALUES (#{extensionId}, #{configKey}, #{valueEnc}, #{isSecret}, #{updatedAt})
            ON DUPLICATE KEY UPDATE value_enc = VALUES(value_enc), is_secret = VALUES(is_secret),
                                    updated_at = VALUES(updated_at)
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO extension_global_configs (extension_id, config_key, value_enc, is_secret, updated_at)
            VALUES (#{extensionId}, #{configKey}, #{valueEnc}, #{isSecret}, #{updatedAt})
            ON CONFLICT (extension_id, config_key) DO UPDATE SET value_enc = EXCLUDED.value_enc,
                                    is_secret = EXCLUDED.is_secret, updated_at = EXCLUDED.updated_at
            """, databaseId = "postgres")
    int upsertGlobal(@Param("extensionId") String extensionId,
            @Param("configKey") String configKey,
            @Param("valueEnc") String valueEnc,
            @Param("isSecret") boolean isSecret,
            @Param("updatedAt") Instant updatedAt);

    @Delete("DELETE FROM extension_global_configs WHERE extension_id = #{extensionId}")
    int deleteByExtensionGlobal(@Param("extensionId") String extensionId);

    @Delete("DELETE FROM extension_configs WHERE installation_id = #{installationId}")
    int deleteByInstallation(@Param("installationId") long installationId);
}
