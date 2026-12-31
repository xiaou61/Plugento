package io.github.xiaou61.plugento.eval.persistence;

import java.math.BigDecimal;
import java.time.Instant;

public class EvalRunRow {
    public Long id;
    public Long workspaceId;
    public Long datasetId;
    public String datasetName;
    public Long agentProfileId;
    public Long triggeredBy;
    public String status;
    public Integer totalCases;
    public Integer passedCases;
    public Long avgLatencyMs;
    public Long p95LatencyMs;
    public Long avgTtftMs;
    public BigDecimal totalCost;
    public Double toolAccuracy;
    public Double avgSteps;
    public Integer redundantCalls;
    public Double invalidToolRate;
    public Double avgFirstSuccessStep;
    public String errorMessage;
    public Instant createdAt;
    public Instant startedAt;
    public Instant finishedAt;
}
