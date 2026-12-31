package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class AgentVersionRow {
    public Long id;
    public Long workspaceId;
    public Long agentProfileId;
    public Integer versionNo;
    public String snapshotJson;
    public String changeNote;
    public Long createdBy;
    public Instant createdAt;
}
