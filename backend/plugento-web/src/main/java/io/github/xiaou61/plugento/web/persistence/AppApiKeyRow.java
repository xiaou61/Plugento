package io.github.xiaou61.plugento.web.persistence;

import java.time.Instant;

/** 应用级 API Key 行（ADR-0085）：明文仅创建时返回一次，库内只存 SHA-256 哈希与前缀。 */
public class AppApiKeyRow {
    public Long id;
    public long workspaceId;
    public String name;
    public String keyPrefix;
    public String keyHash;
    public Long agentProfileId;
    public String scopesJson;
    public Boolean enabled;
    public Instant expiresAt;
    public Instant lastUsedAt;
    public long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
