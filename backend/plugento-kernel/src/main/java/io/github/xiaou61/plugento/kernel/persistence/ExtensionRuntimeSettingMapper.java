package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ExtensionRuntimeSettingMapper {

    @Select("SELECT isolation_mode FROM extension_runtime_settings WHERE extension_id = #{extensionId}")
    String findMode(@Param("extensionId") String extensionId);

    @Select("SELECT extension_id, isolation_mode FROM extension_runtime_settings")
    List<ExtensionRuntimeSettingRow> listAll();

    @Insert(value = """
            INSERT INTO extension_runtime_settings (extension_id, isolation_mode, updated_at)
            VALUES (#{extensionId}, #{isolationMode}, #{updatedAt})
            ON DUPLICATE KEY UPDATE isolation_mode = VALUES(isolation_mode), updated_at = VALUES(updated_at)
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO extension_runtime_settings (extension_id, isolation_mode, updated_at)
            VALUES (#{extensionId}, #{isolationMode}, #{updatedAt})
            ON CONFLICT (extension_id) DO UPDATE SET isolation_mode = EXCLUDED.isolation_mode,
                updated_at = EXCLUDED.updated_at
            """, databaseId = "postgres")
    int upsert(@Param("extensionId") String extensionId,
            @Param("isolationMode") String isolationMode,
            @Param("updatedAt") Instant updatedAt);

    @Delete("DELETE FROM extension_runtime_settings WHERE extension_id = #{extensionId}")
    int delete(@Param("extensionId") String extensionId);
}
