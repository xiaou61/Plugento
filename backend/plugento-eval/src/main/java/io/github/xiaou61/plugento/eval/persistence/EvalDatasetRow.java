package io.github.xiaou61.plugento.eval.persistence;

import java.time.Instant;

public class EvalDatasetRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String description;
    public Long agentProfileId;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
