package io.github.xiaou61.plugento.knowledge.persistence;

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
            + "status, error_message, chunk_count, created_by, created_at, updated_at, indexed_at";

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<KnowledgeDocumentRow> listPage(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId}")
    long countByKb(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId} "
            + "AND name = #{name} ORDER BY id ASC")
    List<KnowledgeDocumentRow> listByName(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("name") String name);

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE status IN ('PENDING', 'PARSING', 'EMBEDDING')")
    List<KnowledgeDocumentRow> listUnfinished();

    @Select("SELECT " + COLS + " FROM knowledge_documents WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<KnowledgeDocumentRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO knowledge_documents (workspace_id, kb_id, name, mime_type, size_bytes, checksum_sha256,
                                             stored_path, status, error_message, chunk_count, created_by,
                                             created_at, updated_at, indexed_at)
            VALUES (#{workspaceId}, #{kbId}, #{name}, #{mimeType}, #{sizeBytes}, #{checksumSha256},
                    #{storedPath}, #{status}, #{errorMessage}, #{chunkCount}, #{createdBy},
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

    @Delete("DELETE FROM knowledge_documents WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM knowledge_documents WHERE kb_id = #{kbId} AND workspace_id = #{workspaceId}")
    int deleteByKb(@Param("kbId") long kbId, @Param("workspaceId") long workspaceId);
}
