package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeSourceRunRow {
    public Long id;
    public Long workspaceId;
    public Long sourceId;
    public String triggerType;
    public String status;
    public Integer synced;
    public Integer skipped;
    public Integer archived;
    public String error;
    public Instant startedAt;
    public Instant finishedAt;
}
