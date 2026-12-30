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
public interface KnowledgeChunkMapper {

    @Insert("""
            INSERT INTO knowledge_chunks (workspace_id, kb_id, document_id, ordinal, text, index_text, token_count,
                                          anchor, heading_path, parent_text, content_hash, embedding, embedding_model,
                                          embedding_profile_id, created_at)
            VALUES (#{workspaceId}, #{kbId}, #{documentId}, #{ordinal}, #{text}, #{indexText}, #{tokenCount},
                    #{anchor}, #{headingPath}, #{parentText}, #{contentHash}, #{embedding}, #{embeddingModel},
                    #{embeddingProfileId}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeChunkRow row);

    @Delete("DELETE FROM knowledge_chunks WHERE document_id = #{documentId} AND workspace_id = #{workspaceId}")
    int deleteByDocument(@Param("documentId") long documentId, @Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM knowledge_chunks WHERE kb_id = #{kbId} AND workspace_id = #{workspaceId}")
    int deleteByKb(@Param("kbId") long kbId, @Param("workspaceId") long workspaceId);

    @Select("""
            SELECT id, workspace_id, kb_id, document_id, ordinal, text, index_text, token_count, anchor, heading_path,
                   parent_text, content_hash, embedding_model, embedding_profile_id, created_at,
                   CASE WHEN embedding IS NULL THEN FALSE ELSE TRUE END AS hasEmbedding
            FROM knowledge_chunks
            WHERE workspace_id = #{workspaceId} AND document_id = #{documentId}
            ORDER BY ordinal ASC, id ASC
            """)
    List<KnowledgeChunkRow> listByDocument(@Param("workspaceId") long workspaceId,
            @Param("documentId") long documentId);

    @Select("""
            <script>
            SELECT id, workspace_id, kb_id, document_id, ordinal, text, index_text, token_count, anchor, heading_path,
                   parent_text, content_hash, embedding_model, embedding_profile_id, created_at
            FROM knowledge_chunks
            WHERE workspace_id = #{workspaceId} AND document_id = #{documentId}
              AND ordinal IN <foreach collection="ordinals" item="o" open="(" separator="," close=")">#{o}</foreach>
            ORDER BY ordinal ASC
            </script>
            """)
    List<KnowledgeChunkRow> listByOrdinals(@Param("workspaceId") long workspaceId,
            @Param("documentId") long documentId, @Param("ordinals") List<Integer> ordinals);

    @Select(value = """
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.index_text, c.token_count,
                   c.anchor, c.heading_path, c.parent_text, c.content_hash, c.embedding_model,
                   c.embedding_profile_id, c.created_at,
                   d.name AS documentName, d.source_url AS sourceUrl, d.tags_json AS tagsJson,
                   MATCH(c.index_text) AGAINST (#{query} IN NATURAL LANGUAGE MODE) AS score
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL', 'PARSING', 'EMBEDDING')
              AND c.kb_id IN <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
              <if test="tags != null and tags.size() > 0">
                <foreach collection="tags" item="tag">
                  AND JSON_CONTAINS(COALESCE(d.tags_json, '[]'), JSON_QUOTE(#{tag}))
                </foreach>
              </if>
              AND MATCH(c.index_text) AGAINST (#{query} IN NATURAL LANGUAGE MODE)
            ORDER BY score DESC
            LIMIT #{limit}
            </script>
            """, databaseId = "mysql")
    @Select(value = """
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.index_text, c.token_count,
                   c.anchor, c.heading_path, c.parent_text, c.content_hash, c.embedding_model,
                   c.embedding_profile_id, c.created_at,
                   d.name AS documentName, d.source_url AS sourceUrl, d.tags_json AS tagsJson,
                   CAST(1.0 AS DOUBLE PRECISION) AS score
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL', 'PARSING', 'EMBEDDING')
              AND c.kb_id IN <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
              <if test="tags != null and tags.size() > 0">
                <foreach collection="tags" item="tag">
                  AND CAST(COALESCE(d.tags_json, '[]') AS JSONB) @> jsonb_build_array(CAST(#{tag} AS TEXT))
                </foreach>
              </if>
              AND POSITION(LOWER(#{query}) IN LOWER(COALESCE(c.index_text, c.text))) &gt; 0
            ORDER BY score DESC, c.id ASC
            LIMIT #{limit}
            </script>
            """, databaseId = "postgres")
    List<KnowledgeChunkRow> searchLexical(@Param("workspaceId") long workspaceId,
            @Param("kbIds") List<Long> kbIds, @Param("query") String query, @Param("limit") int limit,
            @Param("tags") List<String> tags);

    @Select(value = """
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.index_text, c.token_count,
                   c.anchor, c.heading_path, c.parent_text, c.content_hash, c.embedding_model,
                   c.embedding_profile_id, c.created_at, d.name AS documentName, d.source_url AS sourceUrl,
                   d.tags_json AS tagsJson
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL', 'PARSING', 'EMBEDDING')
              AND c.kb_id IN <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
              <if test="tags != null and tags.size() > 0">
                <foreach collection="tags" item="tag">
                  AND JSON_CONTAINS(COALESCE(d.tags_json, '[]'), JSON_QUOTE(#{tag}))
                </foreach>
              </if>
              AND LOWER(COALESCE(c.index_text, c.text)) LIKE CONCAT('%', LOWER(#{query}), '%')
            ORDER BY c.id ASC
            LIMIT #{limit}
            </script>
            """, databaseId = "mysql")
    @Select(value = """
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.index_text, c.token_count,
                   c.anchor, c.heading_path, c.parent_text, c.content_hash, c.embedding_model,
                   c.embedding_profile_id, c.created_at, d.name AS documentName, d.source_url AS sourceUrl,
                   d.tags_json AS tagsJson
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL', 'PARSING', 'EMBEDDING')
              AND c.kb_id IN <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
              <if test="tags != null and tags.size() > 0">
                <foreach collection="tags" item="tag">
                  AND CAST(COALESCE(d.tags_json, '[]') AS JSONB) @> jsonb_build_array(CAST(#{tag} AS TEXT))
                </foreach>
              </if>
              AND LOWER(COALESCE(c.index_text, c.text)) LIKE CONCAT('%', LOWER(#{query}), '%')
            ORDER BY c.id ASC
            LIMIT #{limit}
            </script>
            """, databaseId = "postgres")
    List<KnowledgeChunkRow> searchLike(@Param("workspaceId") long workspaceId,
            @Param("kbIds") List<Long> kbIds, @Param("query") String query, @Param("limit") int limit,
            @Param("tags") List<String> tags);

    /**
     * 向量候选分页扫描（知识库 v2）：只取当前 Embedding Profile 写入的向量；
     * 兼容升级前遗留的（embedding_profile_id 为空、embedding_model 相同）旧向量。
     */
    @Select("""
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.token_count,
                   c.anchor, c.heading_path, c.parent_text, c.content_hash, c.embedding, c.embedding_model,
                   c.embedding_profile_id, c.created_at, d.name AS documentName, d.source_url AS sourceUrl
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL', 'PARSING', 'EMBEDDING')
              AND c.kb_id IN <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
              AND c.embedding IS NOT NULL
              AND c.id &gt; #{afterId}
              AND (c.embedding_profile_id = #{profileId}
                   <if test="model != null and model != ''">OR (c.embedding_profile_id IS NULL AND c.embedding_model = #{model})</if>)
            ORDER BY c.id ASC
            LIMIT #{limit}
            </script>
            """)
    List<KnowledgeChunkRow> listEmbeddingsPage(@Param("workspaceId") long workspaceId,
            @Param("kbIds") List<Long> kbIds, @Param("profileId") long profileId, @Param("model") String model,
            @Param("afterId") long afterId, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.index_text, c.token_count,
                   c.anchor, c.heading_path, c.parent_text, c.content_hash, c.embedding_model,
                   c.embedding_profile_id, c.created_at, d.name AS documentName, d.source_url AS sourceUrl,
                   d.tags_json AS tagsJson
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId}
              AND d.status IN ('READY', 'READY_LEXICAL', 'PARSING', 'EMBEDDING')
              AND c.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<KnowledgeChunkRow> findByIds(@Param("workspaceId") long workspaceId, @Param("ids") List<Long> ids);

    /** 不过滤文档状态（归档文档的块仍可读，用于引用过期判断与按分块读取）。 */
    @Select("""
            <script>
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.token_count,
                   c.anchor, c.heading_path, c.parent_text, c.content_hash, c.embedding_model,
                   c.embedding_profile_id, c.created_at, d.name AS documentName, d.source_url AS sourceUrl,
                   d.status AS documentStatus
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId} AND c.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<KnowledgeChunkRow> findByIdsAny(@Param("workspaceId") long workspaceId, @Param("ids") List<Long> ids);

    @Select("""
            SELECT c.id, c.workspace_id, c.kb_id, c.document_id, c.ordinal, c.text, c.token_count,
                   c.anchor, c.heading_path, c.parent_text, c.content_hash, c.embedding_model,
                   c.embedding_profile_id, c.created_at, d.name AS documentName, d.source_url AS sourceUrl,
                   d.status AS documentStatus
            FROM knowledge_chunks c JOIN knowledge_documents d ON d.id = c.document_id
            WHERE c.workspace_id = #{workspaceId} AND c.id = #{chunkId}
            """)
    KnowledgeChunkRow findAnyById(@Param("workspaceId") long workspaceId, @Param("chunkId") long chunkId);

    @Update("""
            UPDATE knowledge_chunks SET text = #{text}, index_text = #{indexText}, token_count = #{tokenCount},
                   content_hash = #{contentHash}, embedding = #{embedding}, embedding_model = #{embeddingModel},
                   embedding_profile_id = #{embeddingProfileId}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateContent(KnowledgeChunkRow row);

    @Select("""
            SELECT id, workspace_id, kb_id, document_id, ordinal, text, index_text, token_count, anchor,
                   heading_path, parent_text, content_hash, embedding, embedding_model, embedding_profile_id,
                   created_at
            FROM knowledge_chunks
            WHERE workspace_id = #{workspaceId} AND document_id = #{documentId}
            ORDER BY ordinal ASC, id ASC
            """)
    List<KnowledgeChunkRow> listWithEmbeddingByDocument(@Param("workspaceId") long workspaceId,
            @Param("documentId") long documentId);
}
