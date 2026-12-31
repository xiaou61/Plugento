package io.github.xiaou61.plugento.eval.persistence;

import java.time.Instant;

public class EvalAnnotationRow {
    public Long id;
    public Long workspaceId;
    public String sourceType;
    public Long sourceId;
    public Long runId;
    public String title;
    public String inputText;
    public String actualText;
    public String note;
    public String tagsJson;
    public String status;
    public Long assigneeId;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
