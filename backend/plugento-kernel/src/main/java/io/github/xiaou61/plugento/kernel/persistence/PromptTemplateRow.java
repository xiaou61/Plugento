package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class PromptTemplateRow {
    public Long id;
    public Long workspaceId;
    public String templateKey;
    public String name;
    public String description;
    public String category;
    public String tagsJson;
    public String content;
    public String variablesJson;
    public Integer currentVersion;
    public Integer publishedVersion;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
