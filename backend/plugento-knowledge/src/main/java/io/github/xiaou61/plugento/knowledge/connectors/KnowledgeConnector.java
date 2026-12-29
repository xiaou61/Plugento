package io.github.xiaou61.plugento.knowledge.connectors;

import java.util.List;
import java.util.Map;

/** 知识文档源连接器 SPI（知识库 v2）：每个内置连接器一种 type，负责配置校验与拉取一批来源文档。 */
public interface KnowledgeConnector {

    record Doc(String title, String content, String externalId, String sourceUrl) {}

    /**
     * @param fullScan 本次是否为来源的完整扫描（true 时上游未再出现的文档会被归档）
     * @param nextCursor 供后续增量使用的游标（预留，可为空）
     */
    record Batch(List<Doc> docs, boolean fullScan, String nextCursor) {
        public Batch(List<Doc> docs, boolean fullScan) {
            this(docs, fullScan, null);
        }
    }

    String type();

    void validate(String configJson, Map<String, String> secrets);

    Batch fetch(String configJson, Map<String, String> secrets, String cursorJson);
}
