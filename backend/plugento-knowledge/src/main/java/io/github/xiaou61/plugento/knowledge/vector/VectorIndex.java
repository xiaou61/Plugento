package io.github.xiaou61.plugento.knowledge.vector;

import java.util.List;

/**
 * 外部向量索引适配器（rc.3 知识库 Phase 3）：默认使用 MySQL 内嵌向量（MysqlVectorIndex）；
 * 配置 plugento.knowledge.vector-index-url 后切换为 HTTP 外部向量库（HttpVectorIndex）。
 */
public interface VectorIndex {

    record Match(long chunkId, double score) {}

    record Entry(long chunkId, float[] vector) {}

    /** 向量候选检索：按相似度降序返回最多 topK 个 chunkId。 */
    List<Match> search(long workspaceId, List<Long> kbIds, float[] queryVector, int topK);

    /** 文档向量写入（重建索引时覆盖该文档）。 */
    default void upsert(long workspaceId, long kbId, long documentId, List<Entry> entries) {}

    /** 删除文档向量。 */
    default void deleteDocument(long workspaceId, long documentId) {}
}
