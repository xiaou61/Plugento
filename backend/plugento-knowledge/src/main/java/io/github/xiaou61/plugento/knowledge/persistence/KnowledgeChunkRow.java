package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeChunkRow {
    public Long id;
    public Long workspaceId;
    public Long kbId;
    public Long documentId;
    public Integer ordinal;
    public String text;
    public String indexText;
    public Integer tokenCount;
    public String anchor;
    public String headingPath;
    public String parentText;
    public String contentHash;
    public byte[] embedding;
    public String embeddingModel;
    public Long embeddingProfileId;
    public Instant createdAt;
    // 以下为联表查询的展示字段
    public String documentName;
    public String documentStatus;
    public String sourceUrl;
    public String tagsJson;
    public Double score;
    public Boolean hasEmbedding;
}
