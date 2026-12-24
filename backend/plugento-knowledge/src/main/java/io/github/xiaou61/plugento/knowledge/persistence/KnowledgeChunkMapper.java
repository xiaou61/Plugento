package io.github.xiaou61.plugento.knowledge.persistence;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface KnowledgeChunkMapper {

    @Insert("""
            INSERT INTO knowledge_chunks (workspace_id, kb_id, document_id, ordinal, text, token_count,
                                          anchor, content_hash, embedding, embedding_model, created_at)
            VALUES (#{workspaceId}, #{kbId}, #{documentId}, #{ordinal}, #{text}, #{tokenCount},
                    #{anchor}, #{contentHash}, #{embedding}, #{embeddingModel}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeChunkRow row);

    @Delete("DELETE FROM knowledge_chunks WHERE document_id = #{documentId} AND workspace_id = #{workspaceId}")
    int deleteByDocument(@Param("documentId") long documentId, @Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM knowledge_chunks WHERE kb_id = #{kbId} AND workspace_id = #{workspaceId}")
    int deleteByKb(@Param("kbId") long kbId, @Param("workspaceId") long workspaceId);

    @Select("""
            SELECT id, workspace_id, kb_id, document_id, ordinal, text, token_count, anchor, content_hash,
                   embedding_model, created_at, CASE WHEN embedding IS NULL THEN 0 ELSE 1 END AS hasEmbedding
            FROM knowledge_chunks
            WHERE workspace_id = #{workspaceId} AND document_id = #{documentId}
            ORDER BY ordinal ASC, id ASC
            """)
    List<KnowledgeChunkRow> listByDocument(@Param("workspaceId") long workspaceId,
            @Param("documentId") long documentId);

    @Select("""
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.token_count,
                   c.anchor, c.content_hash, c.embedding_model, c.created_at,
                   d.name AS documentName,
                   MATCH(c.text) AGAINST (#{query} IN NATURAL LANGUAGE MODE) AS score
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL')
              AND c.kb_id IN <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
              AND MATCH(c.text) AGAINST (#{query} IN NATURAL LANGUAGE MODE)
            ORDER BY score DESC
            LIMIT #{limit}
            </script>
            """)
    List<KnowledgeChunkRow> searchLexical(@Param("workspaceId") long workspaceId,
            @Param("kbIds") List<Long> kbIds, @Param("query") String query, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.token_count,
                   c.anchor, c.content_hash, c.embedding_model, c.created_at, d.name AS documentName
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL')
              AND c.kb_id IN <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
              AND LOWER(c.text) LIKE CONCAT('%', LOWER(#{query}), '%')
            ORDER BY c.id ASC
            LIMIT #{limit}
            </script>
            """)
    List<KnowledgeChunkRow> searchLike(@Param("workspaceId") long workspaceId,
            @Param("kbIds") List<Long> kbIds, @Param("query") String query, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.token_count,
                   c.anchor, c.content_hash, c.embedding, c.embedding_model, c.created_at, d.name AS documentName
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL')
              AND c.kb_id IN <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
              AND c.embedding IS NOT NULL
            LIMIT #{limit}
            </script>
            """)
    List<KnowledgeChunkRow> listWithEmbeddings(@Param("workspaceId") long workspaceId,
            @Param("kbIds") List<Long> kbIds, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.token_count,
                   c.anchor, c.content_hash, c.embedding_model, c.created_at, d.name AS documentName
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId} AND c.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<KnowledgeChunkRow> findByIds(@Param("workspaceId") long workspaceId, @Param("ids") List<Long> ids);
}
