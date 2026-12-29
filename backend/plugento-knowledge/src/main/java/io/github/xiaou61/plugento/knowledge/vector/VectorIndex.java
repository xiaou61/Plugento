package io.github.xiaou61.plugento.knowledge.vector;

import java.util.List;

/**
 * 向量索引适配器：默认使用 MySQL 内嵌向量（MysqlVectorIndex）；
 * 配置 plugento.knowledge.vector-index-url 后切换为 HTTP 外部向量库（HttpVectorIndex）。
 */
public interface VectorIndex {

    record Match(long chunkId, double score) {}

    record Entry(long chunkId, float[] vector) {}

    /**
     * 向量候选检索：按相似度降序返回最多 topK 个 chunkId。
     * embeddingProfileId / embeddingModel 用于只检索同一 Embedding 配置写入的向量（避免跨模型余弦）。
     */
    List<Match> search(long workspaceId, List<Long> kbIds, float[] queryVector, int topK, Long embeddingProfileId,
            String embeddingModel);

    /** 文档向量写入（重建索引时覆盖该文档）。 */
    default void upsert(long workspaceId, long kbId, long documentId, List<Entry> entries) {}

    /** 删除文档向量。 */
    default void deleteDocument(long workspaceId, long documentId) {}
}
