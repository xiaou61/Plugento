package io.github.xiaou61.plugento.knowledge.vector;

import io.github.xiaou61.plugento.knowledge.parse.EmbeddingClient;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 内置向量索引：向量随分块存在 MySQL，检索时在库内计算余弦相似度（首版 20k chunks 规模内）。 */
public class MysqlVectorIndex implements VectorIndex {

    private static final int MAX_CANDIDATES = 2000;

    private final KnowledgeChunkMapper chunkMapper;

    public MysqlVectorIndex(KnowledgeChunkMapper chunkMapper) {
        this.chunkMapper = chunkMapper;
    }

    @Override
    public List<Match> search(long workspaceId, List<Long> kbIds, float[] queryVector, int topK) {
        List<KnowledgeChunkRow> candidates = chunkMapper.listWithEmbeddings(workspaceId, kbIds, MAX_CANDIDATES);
        List<Match> scored = new ArrayList<>();
        for (KnowledgeChunkRow candidate : candidates) {
            if (candidate.id == null || candidate.embedding == null) {
                continue;
            }
            float[] vector = EmbeddingClient.fromBytes(candidate.embedding);
            double cosine = EmbeddingClient.cosine(queryVector, vector);
            if (cosine > 0) {
                scored.add(new Match(candidate.id, cosine));
            }
        }
        scored.sort(Comparator.comparingDouble(Match::score).reversed());
        return scored.size() > topK ? new ArrayList<>(scored.subList(0, topK)) : scored;
    }
}
