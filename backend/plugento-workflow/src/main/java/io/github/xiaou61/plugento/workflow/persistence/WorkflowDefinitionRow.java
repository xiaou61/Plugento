package io.github.xiaou61.plugento.workflow.persistence;

import java.time.Instant;

public class WorkflowDefinitionRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String description;
    public String stepsJson;
    public Boolean enabled;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
