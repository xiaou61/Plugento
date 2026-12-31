package io.github.xiaou61.plugento.observability.anomaly;

/** 窗口内各 Agent 命中 HIGH/WARN 异常的去重 Run 数。 */
public class AgentAnomalyCountRow {
    public Long agentProfileId;
    public Long anomalies;
}
