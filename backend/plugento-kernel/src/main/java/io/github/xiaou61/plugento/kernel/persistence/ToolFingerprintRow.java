package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** agentic_tool_fingerprints 行（ADR-0103）：trusted=管理员确认的基线，observed=最近观测到的描述/Schema。 */
public class ToolFingerprintRow {
    public Long id;
    public Long workspaceId;
    public String toolName;
    public String extensionId;
    public String trustedFingerprint;
    public String trustedDescription;
    public String trustedSchema;
    public String observedFingerprint;
    public String observedDescription;
    public String observedSchema;
    public String status;
    public Instant detectedAt;
    public Long reviewedBy;
    public Instant reviewedAt;
    public Instant createdAt;
    public Instant updatedAt;
}
