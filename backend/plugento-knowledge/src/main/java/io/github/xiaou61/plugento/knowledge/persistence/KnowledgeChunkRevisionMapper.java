package io.github.xiaou61.plugento.knowledge.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface KnowledgeChunkRevisionMapper {

    String COLS = "id, workspace_id, kb_id, document_id, chunk_id, revision_no, text, anchor, heading_path, "
            + "parent_text, content_hash, created_by, created_at";

    @Insert("""
            INSERT INTO knowledge_chunk_revisions (workspace_id, kb_id, document_id, chunk_id, revision_no,
                                                   text, anchor, heading_path, parent_text, content_hash,
                                                   created_by, created_at)
            VALUES (#{workspaceId}, #{kbId}, #{documentId}, #{chunkId}, #{revisionNo},
                    #{text}, #{anchor}, #{headingPath}, #{parentText}, #{contentHash},
                    #{createdBy}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeChunkRevisionRow row);

    @Select("SELECT COALESCE(MAX(revision_no), 0) FROM knowledge_chunk_revisions "
            + "WHERE workspace_id = #{workspaceId} AND chunk_id = #{chunkId}")
    int maxRevisionNo(@Param("workspaceId") long workspaceId, @Param("chunkId") long chunkId);

    @Select("SELECT " + COLS + " FROM knowledge_chunk_revisions WHERE workspace_id = #{workspaceId} "
            + "AND chunk_id = #{chunkId} ORDER BY revision_no DESC")
    List<KnowledgeChunkRevisionRow> listByChunk(@Param("workspaceId") long workspaceId,
            @Param("chunkId") long chunkId);

    @Select("SELECT " + COLS + " FROM knowledge_chunk_revisions WHERE workspace_id = #{workspaceId} "
            + "AND chunk_id = #{chunkId} AND revision_no = #{revisionNo}")
    Optional<KnowledgeChunkRevisionRow> find(@Param("workspaceId") long workspaceId,
            @Param("chunkId") long chunkId, @Param("revisionNo") int revisionNo);

    @Delete("DELETE FROM knowledge_chunk_revisions WHERE workspace_id = #{workspaceId} AND document_id = #{documentId}")
    int deleteByDocument(@Param("workspaceId") long workspaceId, @Param("documentId") long documentId);

    @Delete("DELETE FROM knowledge_chunk_revisions WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId}")
    int deleteByKb(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);
}
