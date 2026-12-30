package io.github.xiaou61.plugento.web.persistence;

import java.time.Instant;

/** OAuth2 客户端行（ADR-0085）：明文 clientSecret 仅创建时返回一次，库内只存 SHA-256 哈希与前缀。 */
public class OAuthClientRow {
    public Long id;
    public long workspaceId;
    public String name;
    public String clientId;
    public String secretPrefix;
    public String secretHash;
    public String scopesJson;
    public Boolean enabled;
    public long createdBy;
    public Instant lastUsedAt;
    public Instant createdAt;
    public Instant updatedAt;
}
