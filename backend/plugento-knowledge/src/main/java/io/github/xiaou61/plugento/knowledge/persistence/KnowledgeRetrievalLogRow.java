package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeRetrievalLogRow {
    public Long id;
    public Long workspaceId;
    public String kbIdsJson;
    public String source;
    public Long runId;
    public Long sessionId;
    public String query;
    public Integer mode;
    public Integer candidates;
    public Integer judged;
    public Integer hits;
    public Double topScore;
    public Integer rounds;
    public Integer latencyMs;
    public Integer noHit;
    public Instant createdAt;
}
