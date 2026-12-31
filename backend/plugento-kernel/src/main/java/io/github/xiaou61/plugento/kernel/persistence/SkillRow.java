package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class SkillRow {
    public Long id;
    public Long workspaceId;
    public String extensionId;
    public String skillKey;
    public String name;
    public String description;
    public String promptMd;
    public Boolean enabled;
    public Instant createdAt;
    /** 来源：local / template / import（插件技能不落库，由 ExtensionManager 提供）。 */
    public String source;
    /** 信任等级：local / community（插件技能在视图层标 official）。 */
    public String trustLevel;
    public String license;
    public String compatibility;
    public String metadataJson;
    public String allowedTools;
    public String contentHash;
}
