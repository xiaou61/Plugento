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
public interface KnowledgeDocumentMapper {

    String COLS = "id, workspace_id, kb_id, name, mime_type, size_bytes, checksum_sha256, stored_path, "
            + "status, error_message, chunk_count, embedding_profile_id, embedding_model, source_id, external_id, "
            + "source_url, source_updated_at, tags_json, summary, toc_json, created_by, created_at, updated_at, indexed_at";

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<KnowledgeDocumentRow> listPage(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId}")
    long countByKb(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "ORDER BY id ASC")
    List<KnowledgeDocumentRow> listByKb(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "AND name = #{name} ORDER BY id ASC")
    List<KnowledgeDocumentRow> listByName(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("name") String name);

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "AND checksum_sha256 = #{checksum} AND status <> 'FAILED' ORDER BY id ASC LIMIT 1")
    Optional<KnowledgeDocumentRow> findByChecksum(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("checksum") String checksum);

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "AND source_id = #{sourceId} AND external_id = #{externalId} ORDER BY id ASC")
    List<KnowledgeDocumentRow> listBySource(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("sourceId") long sourceId, @Param("externalId") String externalId);

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE status IN ('PENDING', 'PARSING', 'EMBEDDING')")
    List<KnowledgeDocumentRow> listUnfinished();

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<KnowledgeDocumentRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO knowledge_documents (workspace_id, kb_id, name, mime_type, size_bytes, checksum_sha256,
                                             stored_path, status, error_message, chunk_count, source_id, external_id,
                                             source_url, source_updated_at, tags_json, created_by,
                                             created_at, updated_at, indexed_at)
            VALUES (#{workspaceId}, #{kbId}, #{name}, #{mimeType}, #{sizeBytes}, #{checksumSha256},
                    #{storedPath}, #{status}, #{errorMessage}, #{chunkCount}, #{sourceId}, #{externalId},
                    #{sourceUrl}, #{sourceUpdatedAt}, #{tagsJson}, #{createdBy},
                    #{createdAt}, #{updatedAt}, #{indexedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeDocumentRow row);

    @Update("""
            UPDATE knowledge_documents SET status = #{status}, error_message = #{errorMessage},
                   chunk_count = #{chunkCount}, updated_at = #{updatedAt}, indexed_at = #{indexedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateStatus(KnowledgeDocumentRow row);

    /** 索引成功：写入状态、分块数与实际使用的 Embedding Profile/模型。 */
    @Update("""
            UPDATE knowledge_documents SET status = #{status}, error_message = #{errorMessage},
                   chunk_count = #{chunkCount}, embedding_profile_id = #{embeddingProfileId},
                   embedding_model = #{embeddingModel}, summary = #{summary}, toc_json = #{tocJson},
                   updated_at = #{updatedAt}, indexed_at = #{indexedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateIndexed(KnowledgeDocumentRow row);

    @Update("UPDATE knowledge_documents SET updated_at = #{now} WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int touchUpdated(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("now") Instant now);

    /** 索引 worker 认领：PENDING，或超过 staleBefore 未更新过的 PARSING/EMBEDDING（重启恢复），置为 PARSING。 */
    @Update("""
            UPDATE knowledge_documents SET status = 'PARSING', error_message = NULL, updated_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
              AND (status = 'PENDING'
                   OR (status IN ('PARSING', 'EMBEDDING') AND updated_at < #{staleBefore}))
            """)
    int claimForIndex(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("now") Instant now,
            @Param("staleBefore") Instant staleBefore);

    @Update("""
            UPDATE knowledge_documents SET status = 'PENDING', updated_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int markPending(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("now") Instant now);

    @Update("""
            UPDATE knowledge_documents SET status = 'PENDING', updated_at = #{now}
            WHERE kb_id = #{kbId} AND workspace_id = #{workspaceId} AND status <> 'ARCHIVED'
            """)
    int markPendingByKb(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId, @Param("now") Instant now);

    @Update("""
            UPDATE knowledge_documents SET source_id = #{sourceId}, external_id = #{externalId},
                   source_url = #{sourceUrl}, updated_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateSourceMeta(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("sourceId") long sourceId, @Param("externalId") String externalId,
            @Param("sourceUrl") String sourceUrl, @Param("now") Instant now);

    @Update("""
            UPDATE knowledge_documents SET tags_json = #{tagsJson}, updated_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateTags(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("tagsJson") String tagsJson, @Param("now") Instant now);

    /** 上游完整扫描后：把该来源未再出现的文档置为 ARCHIVED（保留分块以便历史引用核对）。 */
    @Update("""
            <script>
            UPDATE knowledge_documents SET status = 'ARCHIVED', updated_at = #{now}
            WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} AND source_id = #{sourceId}
              AND status &lt;&gt; 'ARCHIVED'
            <if test="seen != null and seen.size() > 0">
              AND (external_id IS NULL OR external_id NOT IN
              <foreach collection="seen" item="item" open="(" separator="," close=")">#{item}</foreach>)
            </if>
            </script>
            """)
    int archiveMissing(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("sourceId") long sourceId, @Param("seen") List<String> seen, @Param("now") Instant now);

    @Delete("DELETE FROM knowledge_documents WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM knowledge_documents WHERE kb_id = #{kbId} AND workspace_id = #{workspaceId}")
    int deleteByKb(@Param("kbId") long kbId, @Param("workspaceId") long workspaceId);
}
