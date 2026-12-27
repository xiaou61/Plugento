package io.github.xiaou61.plugento.intent;

/** v2-C Embedding 路由复用平台 Embedding 能力的最小端口：未配置或调用失败返回 null。 */
@FunctionalInterface
public interface IntentEmbeddingProvider {
    float[] embed(long workspaceId, String text);
}
