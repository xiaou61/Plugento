package io.github.xiaou61.plugento.observability.performance;

import java.time.Instant;

public class PerfRunRow {
    public Long id;
    public Long agentProfileId;
    public String status;
    public Instant startedAt;
    public Instant finishedAt;
    public Integer promptTokens;
    public Integer completionTokens;
}
