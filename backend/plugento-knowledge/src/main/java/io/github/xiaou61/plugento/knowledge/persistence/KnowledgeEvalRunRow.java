package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeEvalRunRow {
    public Long id;
    public Long workspaceId;
    public Long setId;
    public Integer mode;
    public Integer topK;
    public Integer total;
    public Double top1Accuracy;
    public Double recall;
    public Double mrr;
    public String detailJson;
    public Instant createdAt;
}
