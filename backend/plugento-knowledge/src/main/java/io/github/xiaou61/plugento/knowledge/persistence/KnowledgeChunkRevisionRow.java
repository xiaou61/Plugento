package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeChunkRevisionRow {
    public Long id;
    public Long workspaceId;
    public Long kbId;
    public Long documentId;
    public Long chunkId;
    public Integer revisionNo;
    public String text;
    public String anchor;
    public String headingPath;
    public String parentText;
    public String contentHash;
    public Long createdBy;
    public Instant createdAt;
}
