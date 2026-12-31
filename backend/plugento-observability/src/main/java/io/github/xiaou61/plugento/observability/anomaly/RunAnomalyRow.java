package io.github.xiaou61.plugento.observability.anomaly;

import java.time.Instant;

/** run_anomalies 行及列表查询附带的 Run 摘要字段。 */
public class RunAnomalyRow {
    public Long id;
    public Long workspaceId;
    public Long runId;
    public Long sessionId;
    public Long agentProfileId;
    public String rule;
    public String severity;
    public String summary;
    public String evidenceJson;
    public Instant detectedAt;
    public Instant updatedAt;
    public String runStatus;
    public Integer promptTokens;
    public Integer completionTokens;
    public Instant startedAt;
    public Instant finishedAt;
}
