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
public interface KnowledgeSourceMapper {

    String COLUMNS = "id, workspace_id, kb_id, name, connector_type, config_json, secrets_enc, status, last_error, "
            + "last_sync_at, last_synced_count, sync_interval_minutes, next_sync_at, cursor_json, created_by, "
            + "created_at, updated_at";

    @Insert("""
            INSERT INTO knowledge_sources (workspace_id, kb_id, name, connector_type, config_json, secrets_enc,
                                           status, last_synced_count, sync_interval_minutes, next_sync_at,
                                           created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{kbId}, #{name}, #{connectorType}, #{configJson}, #{secretsEnc},
                    #{status}, #{lastSyncedCount}, #{syncIntervalMinutes}, #{nextSyncAt},
                    #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeSourceRow row);

    @Select("SELECT " + COLUMNS + " FROM knowledge_sources WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "ORDER BY id ASC")
    List<KnowledgeSourceRow> listByBase(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);

    @Select("SELECT " + COLUMNS + " FROM knowledge_sources WHERE id = #{id} AND workspace_id = #{workspaceId} "
            + "AND kb_id = #{kbId}")
    Optional<KnowledgeSourceRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("kbId") long kbId);

    @Select("SELECT " + COLUMNS + " FROM knowledge_sources WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<KnowledgeSourceRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Update("""
            UPDATE knowledge_sources SET name = #{name}, config_json = #{configJson}, secrets_enc = #{secretsEnc},
                   sync_interval_minutes = #{syncIntervalMinutes}, next_sync_at = #{nextSyncAt}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND kb_id = #{kbId}
            """)
    int updateConfig(KnowledgeSourceRow row);

    @Update("""
            UPDATE knowledge_sources SET status = #{status}, last_error = #{lastError},
                   last_sync_at = #{lastSyncAt}, last_synced_count = #{lastSyncedCount}, updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int updateSyncResult(@Param("id") long id, @Param("status") String status,
            @Param("lastError") String lastError, @Param("lastSyncAt") Instant lastSyncAt,
            @Param("lastSyncedCount") int lastSyncedCount, @Param("updatedAt") Instant updatedAt);

    @Select("SELECT " + COLUMNS + " FROM knowledge_sources WHERE sync_interval_minutes > 0 "
            + "AND (next_sync_at IS NULL OR next_sync_at <= #{now}) ORDER BY next_sync_at ASC LIMIT #{limit}")
    List<KnowledgeSourceRow> listDue(@Param("now") Instant now, @Param("limit") int limit);

    /** 定时认领：仅当到期时间仍不大于 now 时更新下一次同步时间（多实例安全）。 */
    @Update("""
            UPDATE knowledge_sources SET next_sync_at = #{nextSyncAt}, updated_at = #{now}
            WHERE id = #{id} AND sync_interval_minutes > 0
              AND (next_sync_at IS NULL OR next_sync_at <= #{now})
            """)
    int claimDue(@Param("id") long id, @Param("nextSyncAt") Instant nextSyncAt, @Param("now") Instant now);

    @Update("UPDATE knowledge_sources SET next_sync_at = #{nextSyncAt}, updated_at = #{now} WHERE id = #{id}")
    int updateNextSync(@Param("id") long id, @Param("nextSyncAt") Instant nextSyncAt, @Param("now") Instant now);

    @Delete("DELETE FROM knowledge_sources WHERE id = #{id} AND workspace_id = #{workspaceId} AND kb_id = #{kbId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("kbId") long kbId);
}
