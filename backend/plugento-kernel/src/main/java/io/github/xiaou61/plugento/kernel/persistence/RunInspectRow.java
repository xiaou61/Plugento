package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** 运行异常巡检读取的已完成 Run 行（含会话所属工作区）。 */
public class RunInspectRow {
    public Long id;
    public Long workspaceId;
    public Long sessionId;
    public Long agentProfileId;
    public String status;
    public Integer promptTokens;
    public Integer completionTokens;
    public Instant startedAt;
    public Instant finishedAt;
}
