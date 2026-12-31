package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentRow;
import io.github.xiaou61.plugento.knowledge.retrieve.RetrievalCache;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 分块替换事务：先完整解析与向量化，再在一个事务里删旧块 / 插新块 / 更新文档状态。 */
@Component
public class KnowledgeChunkStore {

    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final RetrievalCache retrievalCache;

    public KnowledgeChunkStore(KnowledgeChunkMapper chunkMapper, KnowledgeDocumentMapper documentMapper,
            RetrievalCache retrievalCache) {
        this.chunkMapper = chunkMapper;
        this.documentMapper = documentMapper;
        this.retrievalCache = retrievalCache;
    }

    @Transactional
    public void replaceChunks(KnowledgeDocumentRow doc, List<KnowledgeChunkRow> chunks, String embeddingModel,
            Long embeddingProfileId, String status) {
        chunkMapper.deleteByDocument(doc.id, doc.workspaceId);
        for (KnowledgeChunkRow chunk : chunks) {
            chunkMapper.insert(chunk);
        }
        Instant now = Instant.now();
        doc.chunkCount = chunks.size();
        doc.status = status;
        doc.errorMessage = null;
        doc.embeddingModel = embeddingModel;
        doc.embeddingProfileId = embeddingProfileId;
        doc.indexedAt = now;
        doc.updatedAt = now;
        documentMapper.updateIndexed(doc);
        retrievalCache.invalidate(doc.workspaceId);
    }
}
