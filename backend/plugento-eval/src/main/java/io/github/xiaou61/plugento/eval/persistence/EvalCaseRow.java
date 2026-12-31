package io.github.xiaou61.plugento.eval.persistence;

import java.time.Instant;

public class EvalCaseRow {
    public Long id;
    public Long datasetId;
    public Long workspaceId;
    public String name;
    public String inputText;
    public String expectedText;
    public String matchMode;
    public String expectedToolsJson;
    public String followUpsJson;
    public String mockResponsesJson;
    public Instant createdAt;
}
