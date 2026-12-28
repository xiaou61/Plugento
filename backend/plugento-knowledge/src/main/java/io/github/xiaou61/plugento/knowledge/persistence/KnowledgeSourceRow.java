package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

/** 知识文档源（knowledge_sources，rc.3 Phase 3；connector_type=http-json，config_json 含 url）。 */
public class KnowledgeSourceRow {
    public Long id;
    public Long workspaceId;
    public Long kbId;
    public String name;
    public String connectorType;
    public String configJson;
    public String secretsEnc;
    public String status;
    public String lastError;
    public Instant lastSyncAt;
    public Integer lastSyncedCount;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
