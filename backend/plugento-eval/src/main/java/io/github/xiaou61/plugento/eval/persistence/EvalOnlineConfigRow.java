package io.github.xiaou61.plugento.eval.persistence;

import java.time.Instant;

public class EvalOnlineConfigRow {
    public Long workspaceId;
    public Boolean enabled;
    public Integer sampleRate;
    public String rubric;
    public Long updatedBy;
    public Instant updatedAt;
}
