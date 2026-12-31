package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** agentic_security_events 行（ADR-0103）。 */
public class AgenticSecurityEventRow {
    public Long id;
    public Long workspaceId;
    public String eventType;
    public String asi;
    public String severity;
    public String title;
    public String detailJson;
    public Long runId;
    public Long sessionId;
    public Long agentProfileId;
    public String status;
    public Long ackedBy;
    public Instant ackedAt;
    public Instant createdAt;
}
