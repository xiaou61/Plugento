package io.github.xiaou61.plugento.eval.persistence;

import java.math.BigDecimal;
import java.time.Instant;

public class EvalExperimentRow {
    public Long id;
    public Long workspaceId;
    public Long datasetId;
    public String datasetName;
    public String name;
    public String status;
    public String variantAJson;
    public String variantBJson;
    public Long runAId;
    public Long runBId;
    public Integer totalCases;
    public Integer winsA;
    public Integer winsB;
    public Integer ties;
    public Double winRateA;
    public Double winRateB;
    public BigDecimal costA;
    public BigDecimal costB;
    public BigDecimal costDiff;
    public String errorMessage;
    public Long createdBy;
    public Instant createdAt;
    public Instant startedAt;
    public Instant finishedAt;
}
