package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeWikiRevisionRow {
    public Long id;
    public long workspaceId;
    public long kbId;
    public long pageId;
    public Integer versionNo;
    public String title;
    public String contentMd;
    public String sourceRefsJson;
    public Long createdBy;
    public Instant createdAt;
}
