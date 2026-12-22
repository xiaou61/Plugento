package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class RunFeedbackRow {
    public Long id;
    public Long workspaceId;
    public Long runId;
    public Long userId;
    public String rating;
    public Instant createdAt;
    public Instant updatedAt;
}
