package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class AgentProfileRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String icon;
    public String avatarStyleJson;
    public String description;
    public String category;
    public String runtimeKind;
    public String systemPrompt;
    public Long promptTemplateId;
    public Integer promptVersionNo;
    public String promptVariablesJson;
    public Long modelProfileId;
    public String skillKeysJson;
    public String pluginKeysJson;
    public String knowledgeBaseKeysJson;
    public Boolean isDefault;
    public Boolean enabled;
    public Integer publishedVersionNo;
    public Integer canaryVersionNo;
    public Integer canaryPercent;
    public Instant createdAt;
    public Instant updatedAt;
}
