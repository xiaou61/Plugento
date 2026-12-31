package io.github.xiaou61.plugento.eval.persistence;

import java.time.Instant;

public class EvalResultRow {
    public Long id;
    public Long runId;
    public Long caseId;
    public String caseName;
    public String inputText;
    public String expectedText;
    public String actualText;
    public Boolean passed;
    public Long latencyMs;
    public String errorMessage;
    public String trajectoryJson;
    public Instant createdAt;
}
