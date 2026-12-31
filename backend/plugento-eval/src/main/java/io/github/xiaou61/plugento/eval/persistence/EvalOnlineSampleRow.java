package io.github.xiaou61.plugento.eval.persistence;

import java.time.Instant;

public class EvalOnlineSampleRow {
    public Long id;
    public Long workspaceId;
    public Long runId;
    public Long sessionId;
    public Long agentProfileId;
    public String status;
    public String verdict;
    public String reason;
    public String inputText;
    public String outputText;
    public Integer promptTokens;
    public Integer completionTokens;
    public Long annotationId;
    public Instant sampledAt;
    public Instant judgedAt;
}
