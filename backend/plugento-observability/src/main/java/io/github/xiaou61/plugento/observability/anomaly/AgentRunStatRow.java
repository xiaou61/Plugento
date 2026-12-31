package io.github.xiaou61.plugento.observability.anomaly;

import java.time.Instant;

/** 监控大盘 byAgent 聚合使用的 Run 原始行。 */
public class AgentRunStatRow {
    public Long agentProfileId;
    public String status;
    public Integer promptTokens;
    public Instant startedAt;
    public Instant finishedAt;
}
