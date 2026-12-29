package io.github.xiaou61.plugento.knowledge.persistence;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface KnowledgeSourceRunMapper {

    String COLS = "id, workspace_id, source_id, trigger_type, status, synced, skipped, archived, error, "
            + "started_at, finished_at";

    @Insert("""
            INSERT INTO knowledge_source_runs (workspace_id, source_id, trigger_type, status, synced, skipped,
                                               archived, error, started_at, finished_at)
            VALUES (#{workspaceId}, #{sourceId}, #{triggerType}, #{status}, #{synced}, #{skipped},
                    #{archived}, #{error}, #{startedAt}, #{finishedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeSourceRunRow row);

    @Update("""
            UPDATE knowledge_source_runs SET status = #{status}, synced = #{synced}, skipped = #{skipped},
                   archived = #{archived}, error = #{error}, finished_at = #{finishedAt}
            WHERE id = #{id}
            """)
    int finish(KnowledgeSourceRunRow row);

    @Select("SELECT " + COLS + " FROM knowledge_source_runs WHERE workspace_id = #{workspaceId} "
            + "AND source_id = #{sourceId} ORDER BY id DESC LIMIT #{limit}")
    List<KnowledgeSourceRunRow> listBySource(@Param("workspaceId") long workspaceId,
            @Param("sourceId") long sourceId, @Param("limit") int limit);

    /** 每个来源只保留最近 50 条同步记录。 */
    @Delete("""
            DELETE FROM knowledge_source_runs WHERE workspace_id = #{workspaceId} AND source_id = #{sourceId}
              AND id < (SELECT keep_id FROM (
                  SELECT id AS keep_id FROM knowledge_source_runs
                  WHERE workspace_id = #{workspaceId} AND source_id = #{sourceId}
                  ORDER BY id DESC LIMIT 1 OFFSET 49
              ) AS t)
            """)
    int prune(@Param("workspaceId") long workspaceId, @Param("sourceId") long sourceId);
}
