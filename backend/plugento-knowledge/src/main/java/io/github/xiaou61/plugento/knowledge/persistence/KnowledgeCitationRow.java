package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeCitationRow {
    public Long id;
    public Long workspaceId;
    public Long runId;
    public Long sessionId;
    public Long kbId;
    public Long documentId;
    public Long chunkId;
    public Integer rankNo;
    public Double score;
    public String documentNameSnapshot;
    public String anchorSnapshot;
    public String snippetSnapshot;
    public String kbNameSnapshot;
    public String sourceUrl;
    public String chunkHash;
    public String documentChecksum;
    public Instant createdAt;
}
