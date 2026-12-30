package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkspaceSettingMapper {

    @Select("""
            SELECT id, workspace_id, setting_key, value_json, updated_at
            FROM workspace_settings WHERE workspace_id = #{workspaceId}
            """)
    List<WorkspaceSettingRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Insert(value = """
            INSERT INTO workspace_settings (workspace_id, setting_key, value_json, updated_at)
            VALUES (#{workspaceId}, #{settingKey}, #{valueJson}, #{updatedAt})
            ON DUPLICATE KEY UPDATE value_json = VALUES(value_json), updated_at = VALUES(updated_at)
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO workspace_settings (workspace_id, setting_key, value_json, updated_at)
            VALUES (#{workspaceId}, #{settingKey}, #{valueJson}, #{updatedAt})
            ON CONFLICT (workspace_id, setting_key) DO UPDATE SET value_json = EXCLUDED.value_json,
                updated_at = EXCLUDED.updated_at
            """, databaseId = "postgres")
    int upsert(@Param("workspaceId") long workspaceId, @Param("settingKey") String settingKey,
            @Param("valueJson") String valueJson, @Param("updatedAt") Instant updatedAt);

    @Delete("DELETE FROM workspace_settings WHERE workspace_id = #{workspaceId} AND setting_key = #{settingKey}")
    int delete(@Param("workspaceId") long workspaceId, @Param("settingKey") String settingKey);
}
