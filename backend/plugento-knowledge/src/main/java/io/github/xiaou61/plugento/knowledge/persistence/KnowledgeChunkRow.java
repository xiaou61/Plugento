package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeChunkRow {
    public Long id;
    public Long workspaceId;
    public Long kbId;
    public Long documentId;
    public Integer ordinal;
    public String text;
    public Integer tokenCount;
    public String anchor;
    public String contentHash;
    public byte[] embedding;
    public String embeddingModel;
    public Instant createdAt;
    public String documentName;
    public Double score;
    public Boolean hasEmbedding;
}
