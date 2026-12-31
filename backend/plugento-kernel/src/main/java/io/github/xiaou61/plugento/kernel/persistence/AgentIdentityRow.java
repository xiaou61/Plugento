package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** agent_identities 行（ADR-0104）：工作负载身份密钥；私钥为 SecretBox 密文，不落明文。 */
public class AgentIdentityRow {
    public Long id;
    public Long workspaceId;
    public String subjectType;
    public Long subjectId;
    public String subjectName;
    public String kid;
    public String algorithm;
    public String publicKeyJwk;
    public String privateKeyEnc;
    public String status;
    public Instant createdAt;
    public Instant rotatedAt;
    public Instant retiredAt;
    public Instant lastUsedAt;
}
