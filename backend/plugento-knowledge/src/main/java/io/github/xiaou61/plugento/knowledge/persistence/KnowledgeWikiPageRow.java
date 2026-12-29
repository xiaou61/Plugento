package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeWikiPageRow {
    public Long id;
    public long workspaceId;
    public long kbId;
    public String slug;
    public String title;
    public String contentMd;
    public String sourceRefsJson;
    public String status;
    public Integer versionNo;
    public Long createdBy;
    public Long updatedBy;
    public Instant createdAt;
    public Instant updatedAt;
}
