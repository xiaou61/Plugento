package io.github.xiaou61.plugento.knowledge.retrieve;

/** 检索命中：text 为检索用子块正文，contextText 为注入 / 引用用上下文（父段或邻块合并）。 */
public record KnowledgeHit(long kbId, long documentId, long chunkId, String documentName, String anchor, String text,
        double score, String headingPath, String contextText, String sourceUrl, int ordinal, String contentHash) {

    public String injectText() {
        return contextText == null || contextText.isBlank() ? text : contextText;
    }
}
