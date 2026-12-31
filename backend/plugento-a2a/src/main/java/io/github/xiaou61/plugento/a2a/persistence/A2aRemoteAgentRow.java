package io.github.xiaou61.plugento.a2a.persistence;

import java.time.Instant;

public class A2aRemoteAgentRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String description;
    public String agentCardUrl;
    public String endpointUrl;
    public String protocolBinding;
    public String protocolVersion;
    public String tenant;
    public String trustLevel;
    public String authType;
    public String authHeaderName;
    /** 加密后的凭据（SecretBox 密文），只写不回显。 */
    public String authSecretEnc;
    public String cardJson;
    public Boolean cardSigned;
    public Boolean signatureVerified;
    public Boolean enabled;
    public String lastError;
    public Instant lastCheckedAt;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
