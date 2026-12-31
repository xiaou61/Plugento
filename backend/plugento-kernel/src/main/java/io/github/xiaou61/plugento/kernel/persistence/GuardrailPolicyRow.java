package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** guardrail_policies 行（ADR-0092）。 */
public class GuardrailPolicyRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String kind;
    public String pattern;
    public String action;
    public String scope;
    public Boolean enabled;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
