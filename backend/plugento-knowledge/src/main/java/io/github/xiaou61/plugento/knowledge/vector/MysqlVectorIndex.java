package io.github.xiaou61.plugento.knowledge.vector;

import io.github.xiaou61.plugento.knowledge.parse.EmbeddingClient;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 内置向量索引：分页扫描当前 Embedding Profile 的向量并计算余弦（单工作区 ≤ 50k 向量化块）。 */
public class MysqlVectorIndex implements VectorIndex {

    private static final int PAGE_SIZE = 2000;

    private final KnowledgeChunkMapper chunkMapper;

    public MysqlVectorIndex(KnowledgeChunkMapper chunkMapper) {
        this.chunkMapper = chunkMapper;
    }

    @Override
    public List<Match> search(long workspaceId, List<Long> kbIds, float[] queryVector, int topK,
            Long embeddingProfileId, String embeddingModel) {
        if (queryVector == null || embeddingProfileId == null) {
            return List.of();
        }
        List<Match> scored = new ArrayList<>();
        long afterId = 0;
        for (;;) {
            List<KnowledgeChunkRow> page = chunkMapper.listEmbeddingsPage(workspaceId, kbIds, embeddingProfileId,
                    embeddingModel, afterId, PAGE_SIZE);
            if (page.isEmpty()) {
                break;
            }
            for (KnowledgeChunkRow candidate : page) {
                if (candidate.id == null || candidate.embedding == null) {
                    continue;
                }
                float[] vector = EmbeddingClient.fromBytes(candidate.embedding);
                double cosine = EmbeddingClient.cosine(queryVector, vector);
                if (cosine > 0) {
                    scored.add(new Match(candidate.id, cosine));
                }
            }
            afterId = page.get(page.size() - 1).id;
            if (page.size() < PAGE_SIZE) {
                break;
            }
        }
        scored.sort(Comparator.comparingDouble(Match::score).reversed());
        return scored.size() > topK ? new ArrayList<>(scored.subList(0, topK)) : scored;
    }
}
