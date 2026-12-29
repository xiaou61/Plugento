package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class PromptTemplateVersionRow {
    public Long id;
    public Long workspaceId;
    public Long templateId;
    public Integer versionNo;
    public String content;
    public String variablesJson;
    public String changeNote;
    public Long createdBy;
    public Instant createdAt;
}
