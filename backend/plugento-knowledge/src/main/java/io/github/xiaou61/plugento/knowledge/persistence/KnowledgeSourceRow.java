package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

/** 知识文档源（knowledge_sources）：连接器类型 + 配置 JSON + 加密凭据 + 同步周期。 */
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
    public Integer syncIntervalMinutes;
    public Instant nextSyncAt;
    public String cursorJson;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
