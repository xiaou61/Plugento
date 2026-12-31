package io.github.xiaou61.plugento.observability.performance;

import java.time.Instant;

public class PerfUsageRow {
    public String model;
    public Long agentProfileId;
    public Integer promptTokens;
    public Integer completionTokens;
    public Integer cachedTokens;
    public Long latencyMs;
    public Long ttftMs;
    public Instant createdAt;
}
