package io.github.xiaou61.plugento.external.persistence;

import java.time.Instant;

/** external_agent_sessions 行对象：Plugento 会话与外部底座 ACP 会话的映射，用于多轮 session/load 恢复。 */
public class ExternalAgentSessionRow {
    public Long sessionId;
    public Long workspaceId;
    public String runtimeKey;
    public String acpSessionId;
    public Instant createdAt;
    public Instant updatedAt;
}
