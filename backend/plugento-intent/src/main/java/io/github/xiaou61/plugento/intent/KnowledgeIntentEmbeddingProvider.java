package io.github.xiaou61.plugento.intent;

import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi;
import org.springframework.stereotype.Component;

/** 通过 KnowledgeApi 复用工作区默认 Embedding 服务（知识库未启用/未配置时返回 null，不抛异常）。 */
@Component
public class KnowledgeIntentEmbeddingProvider implements IntentEmbeddingProvider {

    private final KnowledgeApi knowledgeApi;

    public KnowledgeIntentEmbeddingProvider(KnowledgeApi knowledgeApi) {
        this.knowledgeApi = knowledgeApi;
    }

    @Override
    public float[] embed(long workspaceId, String text) {
        return knowledgeApi.embedText(workspaceId, text);
    }
}
